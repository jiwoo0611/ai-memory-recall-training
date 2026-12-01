package com.konkuk.memory.dto.verification;

import java.util.List;

public record QuestionVerificationAssessment(
        String candidateId, VerificationQuestionType questionType, int relevanceScore,
        boolean premiseValid, List<Integer> supportedOptionIndices,
        List<OptionAssessment> optionAssessments, boolean answerUnique,
        List<EvidenceReference> evidenceReferences,
        boolean contradiction, boolean unsupportedAssertion, String reason) {
    public enum Verdict { SUPPORTED, CONTRADICTED, UNKNOWN }
    public enum Scope { PREMISE, OPTION }
    public record OptionAssessment(int index, Verdict verdict, String reason) {}
    public record EvidenceReference(String evidenceId, VerificationEvidenceType evidenceType,
                                    Scope scope, Integer optionIndex, String quote, String observation) {}

    public QuestionVerificationAssessment {
        supportedOptionIndices = List.copyOf(supportedOptionIndices);
        optionAssessments = List.copyOf(optionAssessments);
        evidenceReferences = List.copyOf(evidenceReferences);
    }
    @Override public String toString() { return "QuestionVerificationAssessment[REDACTED]"; }
}
