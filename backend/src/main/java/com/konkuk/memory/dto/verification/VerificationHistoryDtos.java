package com.konkuk.memory.dto.verification;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Public projections only. Never serialize entities or the original provider response. */
public final class VerificationHistoryDtos {
    private VerificationHistoryDtos() {}
    public record PageView<T>(List<T> items, int page, int size, long totalElements) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CandidateView(String candidateId, String generationJobId, Instant createdAt,
                                boolean detailsAvailable, CandidateDetail detail) {}
    public record CandidateDetail(VerificationQuestionType questionType, String question, List<String> options,
                                  int generatorAnswerIndex, Integer generationQualityScore, boolean selected,
                                  Long selectedQuestionId, AttemptView latestEvaluation) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AttemptView(int attemptNumber, Instant evaluatedAt, boolean detailsAvailable, AttemptDetail detail) {}
    public record OptionJudgment(int index, String verdict, String reason) {}
    public record EvidenceReference(String evidenceId, String evidenceType, String scope, Integer optionIndex,
                                    String source, String sourceReference) {}
    public record AttemptDetail(QuestionVerificationStatus status, Integer relevanceScore, Boolean validEvidence,
                                Boolean premiseValid, Boolean contradiction, Boolean unsupportedAssertion,
                                Boolean answerUnique, List<Integer> independentAnswerIndices,
                                List<OptionJudgment> optionJudgments, List<EvidenceReference> evidenceReferences,
                                String reason, List<String> reasonCodes, String errorCode,
                                String provider, String requestedModel, String responseModel, String criteriaVersion) {}
    public record Counts(long candidates, long pending, long pass, long fail, long unverified) {}
    public record Statistics(String generationJobId, String aggregationBasis, long totalCandidates,
                             long totalAttempts, long pendingCandidates, long passCandidates, long failCandidates,
                             long unverifiedCandidates, long evaluatedCandidates, Double passRateAllCandidates,
                             Double passRateEvaluatedCandidates, Double averageRelevanceScore,
                             Map<VerificationQuestionType, Counts> byQuestionType,
                             Map<String, Long> failReasonCandidateCounts) {}
}
