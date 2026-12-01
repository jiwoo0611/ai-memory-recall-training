package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;

class QuestionVerificationDispatchServiceTest {
    QuestionVerificationEvidenceService evidence;
    QuestionVerificationClient client;
    QuestionVerificationPersistenceService writes;
    QuestionVerificationResources resources;
    QuestionVerificationDispatchService service;
    QuestionVerificationRequest request;
    PreparedEvidence prepared;
    List<PhotoSelection> photos = List.of(new PhotoSelection(1L, null, null));
    @BeforeEach void init() {
        evidence = mock(QuestionVerificationEvidenceService.class); client = mock(QuestionVerificationClient.class);
        writes = mock(QuestionVerificationPersistenceService.class); resources = new QuestionVerificationResources(MAPPER);
        request = request(VerificationQuestionType.PHOTO_DIRECT, VerificationEvidenceType.IMAGE);
        prepared = new PreparedEvidence(request, 10, "v1", "hash", photos, List.of(), new DeterministicCheck("NOT_APPLICABLE", null, List.of()));
        service = new QuestionVerificationDispatchService(evidence, client, writes, new QuestionVerificationProperties(true,"mock","mock-model"), resources);
        when(evidence.prepare(1, request.candidateId(), photos)).thenReturn(new PreparationResult(PreparationStatus.READY,prepared));
        when(evidence.revalidate(1,prepared)).thenReturn(new PreparationResult(PreparationStatus.READY,prepared));
    }
    @Test void consentMissingNeverCallsClientAndIsUnverified() {
        when(evidence.prepare(1,request.candidateId(),photos)).thenReturn(PreparationResult.blocked(PreparationStatus.CONSENT_REQUIRED));
        assertThat(service.verify(1,request,photos).errorCode()).isEqualTo("CONSENT_REQUIRED");
        verifyNoInteractions(client);
        verify(writes).appendPreparedEvaluation(eq(1L),eq(request.candidateId()),eq(request),argThat(r -> "CONSENT_REQUIRED".equals(r.errorCode())),isNull());
    }
    @Test void withdrawalBeforeDispatchBlocks() {
        when(evidence.revalidate(1,prepared)).thenReturn(PreparationResult.blocked(PreparationStatus.CONSENT_REQUIRED));
        assertThat(service.verify(1,request,photos).errorCode()).isEqualTo("CONSENT_REQUIRED"); verifyNoInteractions(client);
    }
    @Test void changedEvidenceBlocks() {
        when(evidence.revalidate(1,prepared)).thenReturn(PreparationResult.blocked(PreparationStatus.EVIDENCE_STALE));
        assertThat(service.verify(1,request,photos).errorCode()).isEqualTo("EVIDENCE_STALE"); verifyNoInteractions(client);
    }
    @Test void apiExceptionRecordedAsUnknown() {
        when(client.verify(request)).thenThrow(new IllegalStateException("mock"));
        assertThat(service.verify(1,request,photos).errorCode()).isEqualTo("API_ERROR");
    }
    @Test void withdrawalDuringCallDiscardsModelAssessment() {
        when(client.verify(request)).thenAnswer(call -> { when(evidence.revalidate(1,prepared)).thenReturn(PreparationResult.blocked(PreparationStatus.CONSENT_REQUIRED)); return null; });
        assertThat(service.verify(1,request,photos).errorCode()).isEqualTo("CONSENT_REQUIRED");
    }
    @Test void successfulIndependentResultKeepsSnapshot() throws Exception {
        var validator = new QuestionVerificationResponseValidator(MAPPER,resources);
        var result = new QuestionVerificationClientResult(validator.parse(assessment(request).toString(),request),null,"OPENAI","mock","mock",resources.version(),null);
        when(client.verify(request)).thenReturn(result);
        assertThat(service.verify(1,request,photos).errorCode()).isNull();
        verify(writes).appendPreparedEvaluation(1L,request.candidateId(),request,result,prepared);
    }
    @Test void productionClientWithoutPermitCannotSend() {
        var validator = new QuestionVerificationResponseValidator(MAPPER,resources);
        var raw = new OpenAiQuestionVerificationClient(new QuestionVerificationProperties(true,"mock","mock-model"),resources,validator,MAPPER);
        assertThat(raw.verify(request).errorCode()).isEqualTo("AUTHORIZATION_REQUIRED");
    }
    @Test void disabledDoesNotReadImages() {
        service = new QuestionVerificationDispatchService(evidence,client,writes,new QuestionVerificationProperties(false,"",""),resources);
        assertThat(service.verify(1,request,photos).errorCode()).isEqualTo("DISABLED"); verifyNoInteractions(evidence,client);
    }
}
