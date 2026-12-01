package com.konkuk.memory.controller;

import com.konkuk.memory.service.*;
import com.konkuk.memory.repository.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.util.concurrent.Executor;

@RestController
public class VerifiedQuestionGenerationController {
    public record Start(@NotNull UUID requestId) {}
    private final VerifiedQuestionGenerationService generation; private final VerificationPipelineStore store;
    private final VerificationOwnershipService ownership;private final Executor worker;
    private final TrainingSessionRepository sessions;private final QuestionVerificationQueryService reads;private final JdbcTemplate db;
    public VerifiedQuestionGenerationController(VerifiedQuestionGenerationService generation,VerificationPipelineStore store,
            VerificationOwnershipService ownership,@Qualifier("verificationWorker") Executor worker,TrainingSessionRepository sessions,
            QuestionVerificationQueryService reads,JdbcTemplate db) {
        this.generation=generation;this.store=store;this.ownership=ownership;this.worker=worker;this.sessions=sessions;this.reads=reads;this.db=db;
    }
    @GetMapping("/api/albums/{album}/question-verification-capabilities")
    public Map<String,Boolean> capabilities(@AuthenticationPrincipal Jwt jwt,@PathVariable long album) {
        ownership.album(Long.parseLong(jwt.getSubject()),album);return Map.of("enabled",generation.enabled());
    }
    @PostMapping("/api/albums/{album}/question-generation-jobs")
    public ResponseEntity<VerificationPipelineStore.Progress> start(@AuthenticationPrincipal Jwt jwt,@PathVariable long album,@Valid @RequestBody Start request) {
        long user=Long.parseLong(jwt.getSubject());var run=generation.create(user,album,request.requestId().toString());
        if("QUEUED".equals(run.status())) {
            try {worker.execute(() -> generation.process(user,album,run.jobId()));}
            catch(java.util.concurrent.RejectedExecutionException e) {store.state(run.jobId(),"FAILED","SERVER_BUSY",0,0);}
        }
        return ResponseEntity.accepted().body(store.progress(user,album,run.jobId()));
    }
    @GetMapping("/api/albums/{album}/question-generation-jobs/{job}")
    public VerificationPipelineStore.Progress status(@AuthenticationPrincipal Jwt jwt,@PathVariable long album,@PathVariable String job) {
        long user=Long.parseLong(jwt.getSubject());ownership.album(user,album);return store.progress(user,album,job);
    }
    @GetMapping("/api/users/me/training-sessions/{session}/question-verifications")
    public Object results(@AuthenticationPrincipal Jwt jwt,@PathVariable long session) {
        long user=Long.parseLong(jwt.getSubject());
        sessions.findByIdAndPhoto_User_Id(session,user).orElseThrow(VerificationPipelineStore::missing);
        var root=db.queryForList("SELECT source_session_id FROM verification_retrain_links WHERE target_session_id=?",Long.class,session);
        long source=root.isEmpty()?session:root.get(0);
        var jobs=db.queryForList("SELECT job_key FROM question_verification_jobs WHERE training_session_id=? AND user_id=?",String.class,source,user);
        return jobs.isEmpty()?Map.of("items",List.of()):reads.list(user,jobs.get(0),0,100);
    }
}
