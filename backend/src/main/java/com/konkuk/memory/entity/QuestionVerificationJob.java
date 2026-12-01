package com.konkuk.memory.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "question_verification_jobs")
public class QuestionVerificationJob extends BaseEntity {
    @Column(nullable = false, unique = true, length = 100, updatable = false)
    private String jobKey;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "album_id", nullable = false, updatable = false)
    private Album album;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "training_session_id")
    private TrainingSession trainingSession;
    @Column(nullable = false)
    private boolean sessionBound;
    protected QuestionVerificationJob() {}
    public QuestionVerificationJob(String jobKey, Album album, TrainingSession session) {
        this.jobKey = jobKey; this.album = album; this.user = album.getUser(); this.trainingSession = session;
        this.sessionBound = session != null;
    }
    public void bindSession(TrainingSession session) {
        if (sessionBound) throw new IllegalStateException("Job already bound");
        trainingSession = session; sessionBound = true;
    }
    public String getJobKey() { return jobKey; }
    public User getUser() { return user; }
    public Album getAlbum() { return album; }
    public TrainingSession getTrainingSession() { return trainingSession; }
    public boolean hasBoundSession() { return sessionBound; }
}
