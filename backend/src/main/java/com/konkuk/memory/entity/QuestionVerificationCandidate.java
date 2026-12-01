package com.konkuk.memory.entity;

import com.konkuk.memory.dto.verification.VerificationQuestionType;
import jakarta.persistence.*;

@Entity
@Table(name = "question_verification_candidates")
public class QuestionVerificationCandidate extends BaseEntity {
    @Column(nullable = false, unique = true, length = 100, updatable = false)
    private String candidateKey;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id", nullable = false, updatable = false)
    private QuestionVerificationJob job;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, columnDefinition = "VARCHAR(30)", updatable = false)
    private VerificationQuestionType questionType;
    @Column(nullable = false, columnDefinition = "TEXT", updatable = false)
    private String questionText;
    @Column(nullable = false, columnDefinition = "TEXT", updatable = false)
    private String optionsJson;
    @Column(nullable = false, updatable = false)
    private int generatorAnswerIndex;
    @Column(updatable = false)
    private Integer generationQualityScore;
    @Column(nullable = false)
    private boolean selected;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "selected_question_id", unique = true)
    private Question selectedQuestion;
    protected QuestionVerificationCandidate() {}
    public QuestionVerificationCandidate(String key, QuestionVerificationJob job, VerificationQuestionType type,
            String question, String optionsJson, int answerIndex, Integer qualityScore) {
        this.candidateKey = key; this.job = job; this.questionType = type; this.questionText = question;
        this.optionsJson = optionsJson; this.generatorAnswerIndex = answerIndex; this.generationQualityScore = qualityScore;
    }
    public void select(Question question) {
        if (selected) throw new IllegalStateException("Candidate already selected");
        selected = true; selectedQuestion = question;
    }
    public String getCandidateKey() { return candidateKey; }
    public QuestionVerificationJob getJob() { return job; }
    public VerificationQuestionType getQuestionType() { return questionType; }
    public String getQuestionText() { return questionText; }
    public String getOptionsJson() { return optionsJson; }
    public int getGeneratorAnswerIndex() { return generatorAnswerIndex; }
    public Integer getGenerationQualityScore() { return generationQualityScore; }
    public boolean isSelected() { return selected; }
    public Question getSelectedQuestion() { return selectedQuestion; }
}
