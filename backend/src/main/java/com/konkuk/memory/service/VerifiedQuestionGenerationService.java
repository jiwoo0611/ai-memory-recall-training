package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.entity.Question.Difficulty;
import com.konkuk.memory.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
public class VerifiedQuestionGenerationService {
    static final int MAX_ROUNDS=3,MAX_CALLS=30,MAX_CANDIDATES=45;
    private final QuestionVerificationProperties properties;
    private final AlbumPhotoAnalysisService analysis;
    private final AlbumQuestionReadinessService readiness;
    private final AlbumQuestionContextService contexts;
    private final GeminiQuestionGenerationClient generator;
    private final LocationQuestionFactory locations;
    private final TimelineQuestionFactory timeline;
    private final QuestionVerificationPersistenceService writes;
    private final QuestionVerificationDispatchService dispatch;
    private final QuestionVerificationResources resources;
    private final VerificationPipelineStore store;
    private final VerifiedTrainingPublicationService publication;
    private final AiProcessingConsentService consents;
    public VerifiedQuestionGenerationService(QuestionVerificationProperties properties,AlbumPhotoAnalysisService analysis,
            AlbumQuestionReadinessService readiness,AlbumQuestionContextService contexts,GeminiQuestionGenerationClient generator,
            LocationQuestionFactory locations,TimelineQuestionFactory timeline,QuestionVerificationPersistenceService writes,
            QuestionVerificationDispatchService dispatch,QuestionVerificationResources resources,VerificationPipelineStore store,
            VerifiedTrainingPublicationService publication,AiProcessingConsentService consents) {
        this.properties=properties;this.analysis=analysis;this.readiness=readiness;this.contexts=contexts;this.generator=generator;
        this.locations=locations;this.timeline=timeline;this.writes=writes;this.dispatch=dispatch;this.resources=resources;
        this.store=store;this.publication=publication;this.consents=consents;
    }
    public boolean enabled() {return properties.enabled();}
    public void requireAvailable() {
        if (!enabled()) throw new ApiException(HttpStatus.CONFLICT,"VERIFICATION_DISABLED","추가 AI 검증 기능이 비활성화되어 있습니다.");
        if(properties.apiKey().isBlank()||properties.model().isBlank()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"VERIFICATION_NOT_CONFIGURED","추가 검증 모델의 서버 설정이 필요합니다.");
    }
    public VerificationPipelineStore.Run create(long user,long album,String request) {
        requireAvailable();consents.requireActive(user,album);return store.create(user,album,request);
    }
    public void process(long user,long album,String key) {
        if(!store.claim(key))return;
        int calls=0,rounds=0,count=0; var seen=new ArrayList<GeminiQuestionGenerationClient.GeneratedQuestion>();
        Instant deadline=Instant.now().plusSeconds(180);
        try {
            requireAvailable();consents.requireActive(user,album);
            // Existing analysis is prerequisite; do not trigger an unrelated provider transmission from this worker.
            var ready=readiness.requireReady(user,album);
            var context=contexts.build(user,album,ready.eligiblePhotoIds());
            for(int round=1;round<=MAX_ROUNDS && calls<MAX_CALLS && Instant.now().isBefore(deadline);round++) {
                rounds=round; consents.requireActive(user,album);
                var selected=VerifiedQuestionSelector.select(store.eligible(key));
                if(selected.size()==10)break;
                var missing=VerifiedQuestionSelector.missing(selected);
                var batch=new ArrayList<GeminiQuestionGenerationClient.CandidateItem>();
                if(round==1) {
                    locations.create(context.evidenceJson()).ifPresent(q -> batch.add(new GeminiQuestionGenerationClient.CandidateItem(q,null)));
                    timeline.create(context.evidenceJson()).ifPresent(q -> batch.add(new GeminiQuestionGenerationClient.CandidateItem(q,null)));
                }
                batch.addAll(generator.generateCandidateBatch(context.evidenceJson(),context.photoIds(),
                        new GeminiQuestionGenerationClient.DifficultyQuota(missing.get(Difficulty.EASY),missing.get(Difficulty.MEDIUM),missing.get(Difficulty.HARD))));
                for(var item:batch) {
                    if(++count>MAX_CANDIDATES)break;
                    var q=item.question(); String id="candidate-"+UUID.randomUUID();
                    var type=classify(q); var request=new QuestionVerificationRequest(id,type,q.content(),q.options(),List.of());
                    writes.registerCandidate(user,key,request,q.correctOptionIndex(),q.qualityScore());
                    String local=item.localReason();
                    if(local==null&&seen.stream().anyMatch(old -> GeminiQuestionGenerationClient.duplicate(old,q)))local="DUPLICATE_CANDIDATE";
                    store.payload(id,q,local);seen.add(q);
                    if(local!=null) {writes.appendEvaluation(user,id,request,QuestionVerificationClientResult.unavailable(properties.model(),resources.version(),local));continue;}
                    if(calls>=MAX_CALLS || !Instant.now().isBefore(deadline)) {
                        writes.appendEvaluation(user,id,request,QuestionVerificationClientResult.unavailable(properties.model(),resources.version(),"BUDGET_EXHAUSTED"));continue;
                    }
                    for(int attempt=0;attempt<2 && calls<MAX_CALLS && Instant.now().isBefore(deadline);attempt++) {
                        calls++;store.state(key,"RUNNING",null,rounds,calls);
                        var outcome=dispatch.verify(user,request,VerifiedTrainingPublicationService.selection(q));
                        if(outcome.errorCode()==null || !retryable(outcome.errorCode()))break;
                    }
                }
                var chosen=VerifiedQuestionSelector.select(store.eligible(key));
                if(chosen.size()==10) {publication.publish(user,album,key,context,generator.generationVersion());return;}
            }
            store.state(key,"INSUFFICIENT_QUESTIONS","VERIFIED_QUOTA_NOT_MET",rounds,calls);
        } catch(ApiException e) {store.state(key,"FAILED",VerificationStoredTextSanitizer.code(e.getCode()),rounds,calls);}
        catch(RuntimeException e) {store.state(key,"FAILED","VERIFICATION_INTERNAL_ERROR",rounds,calls);}
    }
    static boolean retryable(String code) {return Set.of("API_ERROR","API_HTTP_429","API_HTTP_500","API_HTTP_502","API_HTTP_503","API_HTTP_504").contains(code);}
    static VerificationQuestionType classify(GeminiQuestionGenerationClient.GeneratedQuestion q) {
        String text=q.content();
        if(text.contains("사용자가 확인"))return VerificationQuestionType.RECALL_GUIDED;
        if(text.matches(".*(순서|먼저|이후|지역|촬영 날짜|촬영일|언제).*"))return VerificationQuestionType.METADATA;
        if(text.matches(".*(먹|마셨|방문|경험|기억|함께|느꼈|했었).*"))return VerificationQuestionType.RECALL_GUIDED;
        return text.matches(".*(보이|색|물체|대상|담긴|모습).*" ) ? VerificationQuestionType.PHOTO_DIRECT : VerificationQuestionType.RECALL_GUIDED;
    }
}
