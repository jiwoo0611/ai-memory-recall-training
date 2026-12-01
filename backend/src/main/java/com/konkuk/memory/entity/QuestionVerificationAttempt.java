package com.konkuk.memory.entity;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationHistoryDtos.*;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.time.Instant;
import java.util.List;

/** Append-only through the service. No setters; ORM updates disabled. */
@Entity @Immutable
@Table(name = "question_verification_attempts", uniqueConstraints = @UniqueConstraint(
        name = "uk_qv_attempt_number", columnNames = {"candidate_id", "attempt_number"}))
public class QuestionVerificationAttempt extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id", nullable = false, updatable = false)
    private QuestionVerificationCandidate candidate;
    @Column(nullable = false, updatable = false) private int attemptNumber;
    @Column(nullable = false, updatable = false) private Instant evaluatedAt;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, columnDefinition = "VARCHAR(30)", updatable = false)
    private QuestionVerificationStatus status;
    @Column(updatable = false) private Integer relevanceScore;
    @Column(updatable = false) private Boolean validEvidence;
    @Column(updatable = false) private Boolean premiseValid;
    @Column(updatable = false) private Boolean contradiction;
    @Column(updatable = false) private Boolean unsupportedAssertion;
    @Column(updatable = false) private Boolean answerUnique;
    @Column(nullable = false, columnDefinition = "TEXT", updatable = false) private String supportedIndicesJson;
    @Column(nullable = false, columnDefinition = "TEXT", updatable = false) private String optionJudgmentsJson;
    @Column(nullable = false, columnDefinition = "TEXT", updatable = false) private String evidenceReferencesJson;
    @Column(columnDefinition = "TEXT", updatable = false) private String reasonText;
    @Column(nullable = false, columnDefinition = "TEXT", updatable = false) private String reasonCodesJson;
    @Column(length = 64, updatable = false) private String errorCode;
    @Column(length = 40, updatable = false) private String provider;
    @Column(length = 160, updatable = false) private String requestedModel;
    @Column(length = 160, updatable = false) private String responseModel;
    @Column(nullable = false, length = 100, updatable = false) private String criteriaVersion;
    protected QuestionVerificationAttempt() {}
    public QuestionVerificationAttempt(QuestionVerificationCandidate candidate, int number, AttemptDetail detail,
            String indicesJson, String judgmentsJson, String referencesJson, String reasonsJson) {
        this.candidate = candidate; this.attemptNumber = number; this.evaluatedAt = Instant.now();
        status = detail.status(); relevanceScore = detail.relevanceScore(); validEvidence = detail.validEvidence();
        premiseValid = detail.premiseValid(); contradiction = detail.contradiction();
        unsupportedAssertion = detail.unsupportedAssertion(); answerUnique = detail.answerUnique();
        supportedIndicesJson = indicesJson; optionJudgmentsJson = judgmentsJson; evidenceReferencesJson = referencesJson;
        reasonText = detail.reason(); reasonCodesJson = reasonsJson; errorCode = detail.errorCode();
        provider = detail.provider(); requestedModel = detail.requestedModel(); responseModel = detail.responseModel();
        criteriaVersion = detail.criteriaVersion();
    }
    public QuestionVerificationCandidate getCandidate() { return candidate; }
    public int getAttemptNumber() { return attemptNumber; }
    public Instant getEvaluatedAt() { return evaluatedAt; }
    public QuestionVerificationStatus getStatus() { return status; }
    public Integer getRelevanceScore() { return relevanceScore; }
    public AttemptDetail details(ObjectMapper mapper) {
        try {
            return new AttemptDetail(status, relevanceScore, validEvidence, premiseValid, contradiction,
                    unsupportedAssertion, answerUnique,
                    mapper.readValue(supportedIndicesJson, new TypeReference<List<Integer>>() {}),
                    mapper.readValue(optionJudgmentsJson, new TypeReference<List<OptionJudgment>>() {}),
                    mapper.readValue(evidenceReferencesJson, new TypeReference<List<EvidenceReference>>() {}),
                    reasonText, mapper.readValue(reasonCodesJson, new TypeReference<List<String>>() {}),
                    errorCode, provider, requestedModel, responseModel, criteriaVersion);
        } catch (java.io.IOException e) { throw new IllegalStateException("Invalid stored verification projection"); }
    }
}
