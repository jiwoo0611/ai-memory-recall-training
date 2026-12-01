package com.konkuk.memory.dto.verification;

import java.util.List;

/** Transient result in phase 1. Persistence and public result DTOs are a later phase. */
public record QuestionVerificationDecision(QuestionVerificationStatus status, Integer relevanceScore,
        Boolean hasValidEvidence, List<String> reasonCodes, QuestionVerificationClientResult evaluation) {
    public QuestionVerificationDecision { reasonCodes = List.copyOf(reasonCodes); }
}
