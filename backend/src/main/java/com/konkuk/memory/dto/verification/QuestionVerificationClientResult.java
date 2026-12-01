package com.konkuk.memory.dto.verification;

/** Failure details are safe codes, never provider bodies, keys or image payloads. */
public record QuestionVerificationClientResult(
        QuestionVerificationAssessment assessment, String errorCode,
        String provider, String requestedModel, String responseModel,
        String criteriaVersion, String responseId) {
    public static QuestionVerificationClientResult unavailable(String model, String version, String code) {
        return new QuestionVerificationClientResult(null, code, "OPENAI", model, null, version, null);
    }
}
