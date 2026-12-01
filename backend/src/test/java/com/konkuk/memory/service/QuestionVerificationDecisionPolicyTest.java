package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.node.*;
import com.konkuk.memory.dto.verification.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;
import static com.konkuk.memory.dto.verification.VerificationEvidenceType.IMAGE;
import static com.konkuk.memory.dto.verification.VerificationEvidenceType.USER_CONFIRMED;
import static com.konkuk.memory.dto.verification.VerificationQuestionType.*;
import static com.konkuk.memory.dto.verification.QuestionVerificationStatus.*;
import static org.assertj.core.api.Assertions.*;

class QuestionVerificationDecisionPolicyTest {
    final QuestionVerificationResources resources = new QuestionVerificationResources(MAPPER);
    final QuestionVerificationResponseValidator validator = new QuestionVerificationResponseValidator(MAPPER, resources);
    final QuestionVerificationDecisionPolicy policy = new QuestionVerificationDecisionPolicy(resources, validator);
    final QuestionVerificationRequest request = request(PHOTO_DIRECT, IMAGE);
    QuestionVerificationDecision decide(QuestionVerificationRequest req, ObjectNode json, int key) throws Exception {
        return policy.decide(req, key, new QuestionVerificationClientResult(validator.parse(json.toString(), req), null,
                "OPENAI", "mock-vision", "mock-vision-snapshot", resources.version(), "resp_mock"));
    }
    @Test void passesIndependentUniqueMatchingAnswer() throws Exception {
        var result = decide(request, assessment(request), 0);
        assertThat(result.status()).isEqualTo(PASS);
        assertThat(result.relevanceScore()).isEqualTo(5);
        assertThat(result.hasValidEvidence()).isTrue();
    }
    @Test void thresholdFourPasses() throws Exception {
        assertThat(decide(request, assessment(request).put("relevanceScore", 4), 0).status()).isEqualTo(PASS);
    }
    @ParameterizedTest @ValueSource(ints = {1, 2, 3}) void lowRelevanceFails(int score) throws Exception {
        assertThat(decide(request, assessment(request).put("relevanceScore", score), 0).reasonCodes()).contains("LOW_RELEVANCE");
    }
    @Test void answerMismatchFails() throws Exception {
        assertThat(decide(request, assessment(request), 1).reasonCodes()).contains("ANSWER_MISMATCH");
    }
    @Test void multipleAnswersFail() throws Exception {
        var a = assessment(request); ((ArrayNode) a.get("supportedOptionIndices")).add(1);
        ((ObjectNode) a.get("optionAssessments").get(1)).put("verdict", "SUPPORTED"); a.put("answerUnique", false);
        assertThat(decide(request, a, 0).reasonCodes()).contains("ANSWER_NOT_UNIQUE");
    }
    @Test void noSupportedAnswerFails() throws Exception {
        var a = assessment(request); a.putArray("supportedOptionIndices"); a.put("answerUnique", false);
        ((ObjectNode) a.get("optionAssessments").get(0)).put("verdict", "UNKNOWN");
        assertThat(decide(request, a, 0).status()).isEqualTo(FAIL);
    }
    @Test void unknownAlternativePreventsUniqueness() throws Exception {
        var a = assessment(request); a.put("answerUnique", false);
        ((ObjectNode) a.at("/optionAssessments/1")).put("verdict", "UNKNOWN");
        assertThat(decide(request, a, 0).reasonCodes()).contains("ANSWER_NOT_UNIQUE");
    }
    @Test void missingEvidenceFailsRatherThanUnverified() throws Exception {
        var a = assessment(request); a.putArray("evidenceReferences");
        assertThat(decide(request, a, 0).reasonCodes()).contains("NO_VALID_EVIDENCE");
    }
    @Test void unsupportedExclusionOfAlternativeCannotPass() throws Exception {
        var a = assessment(request); ((ArrayNode) a.get("evidenceReferences")).remove(4);
        assertThat(decide(request, a, 0).reasonCodes()).contains("NO_VALID_EVIDENCE");
    }
    @ParameterizedTest @CsvSource({"contradiction,CONTRADICTION", "unsupportedAssertion,UNSUPPORTED_ASSERTION"})
    void negativeFlagsFail(String flag, String code) throws Exception {
        assertThat(decide(request, assessment(request).put(flag, true), 0).reasonCodes()).contains(code);
    }
    @Test void invalidPremiseFails() throws Exception {
        assertThat(decide(request, assessment(request).put("premiseValid", false), 0).reasonCodes()).contains("INVALID_PREMISE");
    }
    @Test void recallPhotoAloneCannotConfirmExperience() throws Exception {
        var req = request(RECALL_GUIDED, IMAGE);
        assertThat(decide(req, assessment(req), 0).reasonCodes()).contains("NO_VALID_EVIDENCE");
    }
    @Test void recallUserConfirmationCanGroundAnswer() throws Exception {
        var req = request(RECALL_GUIDED, USER_CONFIRMED);
        assertThat(decide(req, assessment(req), 0).status()).isEqualTo(PASS);
    }
    @Test void metadataUsesProvenanceBackedText() throws Exception {
        var req = request(METADATA, VerificationEvidenceType.METADATA);
        assertThat(decide(req, assessment(req), 0).status()).isEqualTo(PASS);
    }
    @Test void photoDirectCannotUseOnlyMetadata() throws Exception {
        var req = request(PHOTO_DIRECT, VerificationEvidenceType.METADATA);
        assertThat(decide(req, assessment(req), 0).status()).isEqualTo(FAIL);
    }
    @Test void apiFailureIsUnverified() {
        assertThat(policy.decide(request, 0, QuestionVerificationClientResult.unavailable("mock", resources.version(), "API_ERROR")).status()).isEqualTo(UNVERIFIED);
    }
    @ParameterizedTest @ValueSource(ints = {-1, 4}) void invalidServerKeyIsUnverified(int key) throws Exception {
        assertThat(decide(request, assessment(request), key).status()).isEqualTo(UNVERIFIED);
    }
    @Test void policyRevalidatesDirectAssessment() throws Exception {
        var a = validator.parse(assessment(request).toString(), request);
        var other = request(METADATA, VerificationEvidenceType.METADATA);
        assertThat(policy.decide(other, 0, new QuestionVerificationClientResult(a, null, "OPENAI", "mock", "mock", resources.version(), "id")).status()).isEqualTo(UNVERIFIED);
    }
}
