package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.entity.Question;
import com.konkuk.memory.exception.ApiException;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class VerifiedQuestionGenerationServiceTest {
    VerificationPipelineStore store;GeminiQuestionGenerationClient generator;QuestionVerificationDispatchService dispatch;
    QuestionVerificationPersistenceService writes;VerifiedTrainingPublicationService publication;VerifiedQuestionGenerationService service;
    List<VerifiedQuestionSelector.Item> passed;
    @BeforeEach void init() {
        store=mock(VerificationPipelineStore.class);generator=mock(GeminiQuestionGenerationClient.class);dispatch=mock(QuestionVerificationDispatchService.class);
        writes=mock(QuestionVerificationPersistenceService.class);publication=mock(VerifiedTrainingPublicationService.class);
        var readiness=mock(AlbumQuestionReadinessService.class);var ready=new AlbumQuestionReadinessService.Readiness(6,6,Set.of(3L));
        when(readiness.requireReady(1L,2L)).thenReturn(ready);
        var contexts=mock(AlbumQuestionContextService.class);when(contexts.build(eq(1L),eq(2L),any())).thenReturn(new AlbumQuestionContextService.AlbumQuestionContext(2L,3L,Set.of(3L),"{}"));
        var location=mock(LocationQuestionFactory.class);var timeline=mock(TimelineQuestionFactory.class);
        when(location.create(anyString())).thenReturn(Optional.empty());when(timeline.create(anyString())).thenReturn(Optional.empty());
        var resources=new QuestionVerificationResources(QuestionVerificationTestFixtures.MAPPER);
        service=new VerifiedQuestionGenerationService(new QuestionVerificationProperties(true,"mock","mock-model"),mock(AlbumPhotoAnalysisService.class),readiness,contexts,generator,location,timeline,writes,dispatch,resources,store,publication,mock(AiProcessingConsentService.class));
        when(store.claim("job")).thenReturn(true);passed=new ArrayList<>();when(store.eligible("job")).thenAnswer(c->List.copyOf(passed));
    }
    @Test void boundedRegenerationAndTechnicalRetryNeverPublishesShortage() {
        var n=new java.util.concurrent.atomic.AtomicInteger();
        when(generator.generateCandidateBatch(anyString(),anySet(),any())).thenAnswer(c->List.of(new GeminiQuestionGenerationClient.CandidateItem(VerifiedQuestionSelectorTest.question(n.incrementAndGet(),Question.Difficulty.HARD),null)));
        when(dispatch.verify(eq(1L),any(),any())).thenReturn(new QuestionVerificationDispatchService.Outcome(null,"API_HTTP_429"));
        service.process(1,2,"job");verify(generator,times(3)).generateCandidateBatch(anyString(),anySet(),any());
        verify(dispatch,times(6)).verify(eq(1L),any(),any());verifyNoInteractions(publication);
        verify(store).state("job","INSUFFICIENT_QUESTIONS","VERIFIED_QUOTA_NOT_MET",3,6);
    }
    @Test void failIsNotRetriedAndAllCandidatesArePreserved() {
        when(generator.generateCandidateBatch(anyString(),anySet(),any())).thenReturn(List.of(new GeminiQuestionGenerationClient.CandidateItem(VerifiedQuestionSelectorTest.question(1,Question.Difficulty.HARD),null)));
        when(dispatch.verify(eq(1L),any(),any())).thenReturn(new QuestionVerificationDispatchService.Outcome(null,null));
        service.process(1,2,"job");verify(dispatch).verify(eq(1L),any(),any());
        verify(writes,times(3)).registerCandidate(eq(1L),eq("job"),any(),eq(0),eq(80));verifyNoInteractions(publication);
    }
    @Test void generatorFailureHasExplicitStateAndNoPublication() {
        when(generator.generateCandidateBatch(anyString(),anySet(),any())).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"CANDIDATE_GENERATION_UNAVAILABLE","fixture"));
        service.process(1,2,"job");verify(store).state("job","FAILED","CANDIDATE_GENERATION_UNAVAILABLE",1,0);verifyNoInteractions(publication,dispatch);
    }
    @Test void tenPassesPublishOnce() {
        var batch=new ArrayList<GeminiQuestionGenerationClient.CandidateItem>();
        for(int i=0;i<10;i++)batch.add(new GeminiQuestionGenerationClient.CandidateItem(VerifiedQuestionSelectorTest.question(i,i<5?Question.Difficulty.EASY:i<9?Question.Difficulty.MEDIUM:Question.Difficulty.HARD),null));
        when(generator.generateCandidateBatch(anyString(),anySet(),any())).thenReturn(batch);
        doAnswer(c->{String id=c.getArgument(0);var q=(GeminiQuestionGenerationClient.GeneratedQuestion)c.getArgument(1);passed.add(new VerifiedQuestionSelector.Item(id,q));return null;}).when(store).payload(anyString(),any(),isNull());
        when(dispatch.verify(eq(1L),any(),any())).thenReturn(new QuestionVerificationDispatchService.Outcome(null,null));
        service.process(1,2,"job");verify(publication).publish(eq(1L),eq(2L),eq("job"),any(),any());
    }
}
