package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.entity.*;
import com.konkuk.memory.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;

@SpringBootTest(classes=VerificationPipelineIntegrationTest.TestApp.class)
@ActiveProfiles("test")
class VerificationPipelineIntegrationTest {
    static final String DB="jdbc:h2:mem:qv_pipeline_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url",()->DB);p.add("spring.datasource.username",()->"sa");p.add("spring.datasource.password",()->"");p.add("spring.datasource.driver-class-name",()->"org.h2.Driver");
        p.add("spring.flyway.url",()->DB);p.add("spring.flyway.user",()->"sa");p.add("spring.flyway.password",()->"");p.add("spring.flyway.enabled",()->"true");p.add("spring.flyway.clean-disabled",()->"true");
        p.add("spring.jpa.hibernate.ddl-auto",()->"validate");p.add("spring.sql.init.mode",()->"never");p.add("app.ai.question-verification.enabled",()->"false");
    }
    @Configuration @Import({QuestionVerificationEvidenceIntegrationTest.TestApp.class,VerificationPipelineStore.class,
            QuestionGenerationPersistenceService.class,VerifiedTrainingPublicationService.class,VerificationTrainingGuard.class,RecallService.class})
    static class TestApp {
        @Bean @Primary QuestionVerificationProperties enabledProperties(){return new QuestionVerificationProperties(true,"mock","mock-model");}
    }
    @Autowired UserRepository users;@Autowired AlbumRepository albums;@Autowired PhotoRepository photos;
    @Autowired TrainingSessionRepository sessions;@Autowired QuestionRepository questions;
    @Autowired QuestionVerificationPersistenceService writes;@Autowired QuestionVerificationQueryService reads;
    @Autowired QuestionVerificationEvidenceService evidence;@Autowired AiProcessingConsentService consents;
    @Autowired VerificationPipelineStore store;@Autowired VerifiedTrainingPublicationService publication;
    @Autowired VerificationTrainingGuard guard;@Autowired FileStorageService storage;
    @Autowired RecallService recall;
    @Autowired QuestionVerificationResponseValidator validator;@Autowired QuestionVerificationResources resources;
    @Autowired PlatformTransactionManager tx;@Autowired JdbcTemplate db;
    long user,album,photo;String job;byte[] png;
    @BeforeEach void setup() throws Exception {
        reset(storage);png=VerificationPhase3Fixtures.png(6,4);
        new TransactionTemplate(tx).executeWithoutResult(t->{
            var u=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","fixture","owner"));user=u.getId();
            var a=albums.saveAndFlush(new Album(u,"fixture"));album=a.getId();
            photo=photos.saveAndFlush(new Photo(u,a,"synthetic-"+UUID.randomUUID(),"fixture.png","image/png",png.length)).getId();
        });
        when(storage.loadBounded(anyString(),anyInt())).thenReturn(png);
        var policy=consents.get(user,album);consents.grant(user,album,new ConsentGrant(policy.version(),policy.noticeHash(),EnumSet.of(DataScope.QUESTION_AND_OPTIONS,DataScope.PHOTO_PIXELS),true));
        job=store.create(user,album,UUID.randomUUID().toString()).jobId();assertThat(store.claim(job)).isTrue();
    }
    String add(int i,Question.Difficulty difficulty,boolean pass) throws Exception {
        String id="c-"+UUID.randomUUID();var base=VerifiedQuestionSelectorTest.question(i,difficulty);
        var q=new GeminiQuestionGenerationClient.GeneratedQuestion(base.content(),base.type(),difficulty,base.options(),0,List.of(photo),List.of(),true,"fixture",80);
        var req=new QuestionVerificationRequest(id,VerificationQuestionType.PHOTO_DIRECT,q.content(),q.options(),List.of());
        writes.registerCandidate(user,job,req,0,80);store.payload(id,q,null);
        var ready=evidence.prepare(user,id,List.of(new PhotoSelection(photo,null,null)));assertThat(ready.status()).isEqualTo(PreparationStatus.READY);
        var request=ready.prepared().request();var node=assessment(request);
        node.withArray("evidenceReferences").forEach(ref->((com.fasterxml.jackson.databind.node.ObjectNode)ref).put("evidenceId",request.evidence().get(0).id()));
        if(!pass)node.put("relevanceScore",2);
        var evaluation=new QuestionVerificationClientResult(validator.parse(node.toString(),request),null,"OPENAI","mock-model","mock-model",resources.version(),null);
        writes.appendPreparedEvaluation(user,id,request,evaluation,ready.prepared());return id;
    }
    AlbumQuestionContextService.AlbumQuestionContext context(){return new AlbumQuestionContextService.AlbumQuestionContext(album,photo,Set.of(photo),"{\"albumId\":"+album+",\"photos\":[]}");}
    @Test void publishesOnlyTenPassesAndKeepsConsentSnapshot() throws Exception {
        for(int i=0;i<10;i++)add(i,i<5?Question.Difficulty.EASY:i<9?Question.Difficulty.MEDIUM:Question.Difficulty.HARD,true);
        add(99,Question.Difficulty.EASY,false);
        long session=publication.publish(user,album,job,context(),"mock");
        assertThat(questions.findAllByTrainingSession_IdAndTrainingSession_Photo_User_IdOrderByQuestionOrderAsc(session,user)).hasSize(10);
        assertThat(store.progress(user,album,job).status()).isEqualTo("SUCCEEDED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM verification_attempt_contexts WHERE consent_id IS NOT NULL AND snapshot_hash IS NOT NULL",Integer.class)).isGreaterThanOrEqualTo(11);
        assertThat(reads.list(user,job,0,100).items()).allMatch(v->!v.detailsAvailable());
        new TransactionTemplate(tx).executeWithoutResult(t->sessions.findById(session).orElseThrow().markCompleted());
        assertThat(reads.list(user,job,0,100).items()).allMatch(v->v.detailsAvailable());
    }
    @Test void shortageCreatesNoTrainingSession() throws Exception {
        add(1,Question.Difficulty.EASY,true);
        assertThatThrownBy(()->publication.publish(user,album,job,context(),"mock")).hasMessageContaining("부족");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM training_sessions s JOIN photos p ON p.id=s.photo_id WHERE p.user_id=?",Integer.class,user)).isZero();
    }
    @Test void withdrawalPreventsPublicationAndLegacyRetrain() throws Exception {
        for(int i=0;i<10;i++)add(i,i<5?Question.Difficulty.EASY:i<9?Question.Difficulty.MEDIUM:Question.Difficulty.HARD,true);
        consents.revoke(user,album,consents.get(user,album).consent().id());
        assertThatThrownBy(()->publication.publish(user,album,job,context(),"mock")).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
        assertThatThrownBy(()->guard.requireRetrain(user,123,List.of(new Question(null,1,"fixture",Question.Type.PHOTO_CLUE,"{}",true,"fixture","mock",Question.Format.MULTIPLE_CHOICE,"[]","{}")))).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
    }
    @Test void deterministicConflictCanNeverPass() throws Exception {
        String id=add(1,Question.Difficulty.EASY,true);
        var ready=evidence.prepare(user,id,List.of(new PhotoSelection(photo,null,null))).prepared();
        var node=assessment(ready.request());node.withArray("evidenceReferences").forEach(ref->((com.fasterxml.jackson.databind.node.ObjectNode)ref).put("evidenceId",ready.request().evidence().get(0).id()));
        var result=new QuestionVerificationClientResult(validator.parse(node.toString(),ready.request()),null,"OPENAI","mock-model","mock-model",resources.version(),null);
        var conflicting=new PreparedEvidence(ready.request(),ready.consentId(),ready.consentVersion(),ready.snapshotHash(),ready.selection(),ready.traces(),new DeterministicCheck("UNIQUE_MATCH","EXIF_DATE",List.of(1)));
        writes.appendPreparedEvaluation(user,id,ready.request(),result,conflicting);
        assertThat(store.eligible(job)).isEmpty();
        assertThat(db.queryForObject("SELECT relevance_score FROM question_verification_attempts a JOIN question_verification_candidates c ON c.id=a.candidate_id WHERE c.candidate_key=? AND a.attempt_number=2",Integer.class,id)).isEqualTo(5);
    }
    @Test void idempotencyAndOwnership() {
        assertThat(store.get(user,album,job).user()).isEqualTo(user);
        assertThatThrownBy(()->store.get(user+1000,album,job)).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
        assertThat(store.claim(job)).isFalse();
    }
    @Test void verifiedRetrainLinksAuditAndLocksPreviouslyCompletedResults() throws Exception {
        for(int i=0;i<10;i++)add(i,i<5?Question.Difficulty.EASY:i<9?Question.Difficulty.MEDIUM:Question.Difficulty.HARD,true);
        long source=publication.publish(user,album,job,context(),"mock");
        new TransactionTemplate(tx).executeWithoutResult(t->sessions.findById(source).orElseThrow().markCompleted());
        assertThat(reads.list(user,job,0,100).items()).allMatch(v->v.detailsAvailable());
        long target=recall.retrain(user,source,UUID.randomUUID().toString());
        assertThat(guard.root(target)).isEqualTo(source);
        assertThat(questions.findAllByTrainingSession_IdAndTrainingSession_Photo_User_IdOrderByQuestionOrderAsc(target,user)).hasSize(10);
        assertThat(reads.list(user,job,0,100).items()).allMatch(v->!v.detailsAvailable());
        consents.revoke(user,album,consents.get(user,album).consent().id());
        assertThatThrownBy(()->recall.retrain(user,source,UUID.randomUUID().toString())).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
    }
    @Test void existingFreeTextRetrainingIsPreserved() {
        long source=new TransactionTemplate(tx).execute(t->{
            var s=new TrainingSession(photos.findById(photo).orElseThrow());s.markInProgress();s.markCompleted();sessions.saveAndFlush(s);
            questions.saveAndFlush(new Question(s,1,"직접 떠오르는 기억은?",Question.Type.EXPERIENCE,"{}",false,"fixture","legacy"));return s.getId();
        });
        long target=recall.retrain(user,source,UUID.randomUUID().toString());
        assertThat(questions.findAllByTrainingSession_IdAndTrainingSession_Photo_User_IdOrderByQuestionOrderAsc(target,user)).singleElement().extracting(Question::getFormat).isEqualTo(Question.Format.FREE_TEXT);
    }
}
