package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.*;
import java.util.*;
import static com.konkuk.memory.dto.verification.QuestionVerificationAssessment.Scope;
import static com.konkuk.memory.dto.verification.QuestionVerificationStatus.*;

public final class QuestionVerificationDecisionPolicy {
    private final QuestionVerificationResources resources;
    private final QuestionVerificationResponseValidator validator;
    public QuestionVerificationDecisionPolicy(QuestionVerificationResources resources, QuestionVerificationResponseValidator validator) {
        this.resources = resources; this.validator = validator;
    }
    /** Existing generator answer is visible ONLY here, after independent evaluation. Indices are zero-based. */
    public QuestionVerificationDecision decide(QuestionVerificationRequest request, int proposedCorrectOptionIndex,
                                             QuestionVerificationClientResult result) {
        if (result == null || result.errorCode() != null || proposedCorrectOptionIndex < 0 || proposedCorrectOptionIndex > 3)
            return unknown(result, result != null && result.errorCode() != null ? result.errorCode() : "INVALID_INPUT");
        try {
            if (!"OPENAI".equals(result.provider()) || !resources.version().equals(result.criteriaVersion())
                    || result.requestedModel() == null || result.requestedModel().isBlank()
                    || result.responseModel() == null || result.responseModel().isBlank()) return unknown(result, "INVALID_AUDIT_METADATA");
            validator.validate(result.assessment(), request);
        } catch (RuntimeException e) { return unknown(result, "INVALID_RESPONSE"); }
        var a = result.assessment();
        List<String> reasons = new ArrayList<>();
        if (a.relevanceScore() < resources.threshold()) reasons.add("LOW_RELEVANCE");
        if (!a.premiseValid()) reasons.add("INVALID_PREMISE");
        if (a.contradiction()) reasons.add("CONTRADICTION");
        if (a.unsupportedAssertion()) reasons.add("UNSUPPORTED_ASSERTION");
        if (!a.answerUnique()) reasons.add("ANSWER_NOT_UNIQUE");
        if (!a.supportedOptionIndices().equals(List.of(proposedCorrectOptionIndex))) reasons.add("ANSWER_MISMATCH");
        boolean premise = a.evidenceReferences().stream().anyMatch(r -> r.scope() == Scope.PREMISE && appropriate(request.questionType(), r.evidenceType(), false));
        boolean answer = a.evidenceReferences().stream().anyMatch(r -> r.scope() == Scope.OPTION
                && Objects.equals(r.optionIndex(), proposedCorrectOptionIndex) && appropriate(request.questionType(), r.evidenceType(), true));
        boolean grounded = premise && answer;
        // Unknown alternatives cannot establish uniqueness; each exclusion also needs a source.
        for (int index = 0; index < 4; index++) {
            final int optionIndex = index;
            grounded &= a.evidenceReferences().stream().anyMatch(r -> r.scope() == Scope.OPTION
                    && Objects.equals(r.optionIndex(), optionIndex)
                    && appropriate(request.questionType(), r.evidenceType(), true));
        }
        if (!grounded) reasons.add("NO_VALID_EVIDENCE");
        return new QuestionVerificationDecision(reasons.isEmpty() ? PASS : FAIL, a.relevanceScore(), grounded,
                reasons.isEmpty() ? List.of("ALL_CRITERIA_MET") : reasons, result);
    }
    private boolean appropriate(VerificationQuestionType type, VerificationEvidenceType evidence, boolean answer) {
        return switch (type) {
            case PHOTO_DIRECT -> evidence == VerificationEvidenceType.IMAGE;
            case METADATA -> evidence == VerificationEvidenceType.METADATA || evidence == VerificationEvidenceType.USER_CONFIRMED;
            case RECALL_GUIDED -> !answer || evidence == VerificationEvidenceType.USER_CONFIRMED;
        };
    }
    private QuestionVerificationDecision unknown(QuestionVerificationClientResult result, String code) {
        return new QuestionVerificationDecision(UNVERIFIED, null, null, List.of(code), result);
    }
}
