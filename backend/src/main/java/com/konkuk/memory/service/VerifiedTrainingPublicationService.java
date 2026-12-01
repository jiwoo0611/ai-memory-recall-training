package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class VerifiedTrainingPublicationService {
    private final VerificationPipelineStore store;
    private final VerificationEvidenceRepository locks;
    private final QuestionVerificationEvidenceService evidence;
    private final QuestionGenerationPersistenceService training;
    private final QuestionVerificationPersistenceService writes;
    private final QuestionRepository questions;
    private final JdbcTemplate db;
    public VerifiedTrainingPublicationService(VerificationPipelineStore store,VerificationEvidenceRepository locks,
            QuestionVerificationEvidenceService evidence,QuestionGenerationPersistenceService training,
            QuestionVerificationPersistenceService writes,QuestionRepository questions,JdbcTemplate db) {
        this.store=store;this.locks=locks;this.evidence=evidence;this.training=training;this.writes=writes;this.questions=questions;this.db=db;
    }
    @Transactional
    public long publish(long user,long album,String job,AlbumQuestionContextService.AlbumQuestionContext context,String version) {
        if (!locks.lockOwnedAlbum(user,album)) throw VerificationPipelineStore.missing();
        var runtime=db.queryForList("SELECT status,session_id FROM verification_job_runs WHERE job_key=? AND user_id=? AND album_id=? FOR UPDATE",job,user,album);
        if (runtime.isEmpty()) throw VerificationPipelineStore.missing();
        if ("SUCCEEDED".equals(runtime.get(0).get("status"))) return ((Number)runtime.get(0).get("session_id")).longValue();
        if (!"RUNNING".equals(runtime.get(0).get("status"))) throw blocked("JOB_NOT_RUNNING");
        var chosen=VerifiedQuestionSelector.select(store.eligible(job));
        if (chosen.size()!=10 || VerifiedQuestionSelector.missing(chosen).values().stream().anyMatch(n -> n!=0)) throw blocked("INSUFFICIENT_QUESTIONS");
        chosen.stream().flatMap(i -> i.question().evidencePhotoIds().stream()).distinct().sorted().forEach(id -> {
            if (db.queryForList("SELECT id FROM photos WHERE id=? AND user_id=? AND album_id=? FOR UPDATE",id,user,album).isEmpty()) throw blocked("EVIDENCE_CHANGED");
        });
        for (var item:chosen) {
            var fresh=evidence.prepare(user,item.id(),selection(item.question()));
            if (fresh.status()!=PreparationStatus.READY || !Objects.equals(store.snapshot(item.id()),fresh.prepared().snapshotHash())) throw blocked("EVIDENCE_CHANGED");
        }
        long session=training.start(user,album,context.anchorPhotoId());
        writes.bindSession(user,job,session);
        training.complete(user,session,context.evidenceJson(),chosen.stream().map(VerifiedQuestionSelector.Item::question).toList(),version);
        var saved=questions.findAllByTrainingSession_IdAndTrainingSession_Photo_User_IdOrderByQuestionOrderAsc(session,user);
        if (saved.size()!=10) throw blocked("PUBLICATION_CONFLICT");
        for(int i=0;i<10;i++) writes.markSelected(user,chosen.get(i).id(),saved.get(i).getId());
        db.update("UPDATE verification_job_runs SET status='SUCCEEDED',session_id=?,reason_code=NULL,updated_at=CURRENT_TIMESTAMP WHERE job_key=?",session,job);
        return session;
    }
    static List<PhotoSelection> selection(GeminiQuestionGenerationClient.GeneratedQuestion q) {
        return q.evidencePhotoIds().stream().map(id -> new PhotoSelection(id,null,null)).toList();
    }
    static ApiException blocked(String code) { return new ApiException(HttpStatus.CONFLICT,code,"검증된 문항이 부족하거나 동의·근거가 변경되었습니다. 사진 보관함에서 확인 후 재시도하세요."); }
}
