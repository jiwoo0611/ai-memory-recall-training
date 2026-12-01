package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.entity.Question.Difficulty;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.VerificationEvidenceRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class VerificationPipelineStore {
    public record Run(String jobId,long user,long album,String status,String reason,int rounds,int calls,Long sessionId) {}
    public record Progress(String jobId,String status,String reasonCode,int rounds,int verificationCalls,Long sessionId,
                           Map<Difficulty,Integer> missing,boolean retryable) {}
    private final JdbcTemplate db; private final ObjectMapper mapper;
    private final VerificationEvidenceRepository locks;
    private final QuestionVerificationPersistenceService writes;
    public VerificationPipelineStore(JdbcTemplate db,ObjectMapper mapper,VerificationEvidenceRepository locks,QuestionVerificationPersistenceService writes) {
        this.db=db; this.mapper=mapper; this.locks=locks; this.writes=writes;
    }
    @Transactional
    public Run create(long user,long album,String request) {
        if (request==null || !request.matches("[A-Za-z0-9_-]{1,100}")) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST_ID","요청 식별자를 확인하세요.");
        db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE",user);
        if (!locks.lockOwnedAlbum(user,album)) throw missing();
        var old=db.query("SELECT * FROM verification_job_runs WHERE user_id=? AND album_id=? AND request_key=?",this::row,user,album,request);
        if (!old.isEmpty()) return old.get(0);
        Integer active=db.queryForObject("SELECT COUNT(*) FROM verification_job_runs WHERE user_id=? AND status IN ('QUEUED','RUNNING') AND created_at>?",Integer.class,user,java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(300)));
        if (active!=null && active>0) throw new ApiException(HttpStatus.CONFLICT,"VERIFICATION_ALREADY_RUNNING","진행 중인 검증이 있습니다. 완료 후 다시 시도하세요.");
        Integer recent=db.queryForObject("SELECT COUNT(*) FROM verification_job_runs WHERE user_id=? AND created_at>?",Integer.class,user,java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(3600)));
        if (recent!=null && recent>=6) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"VERIFICATION_RATE_LIMIT","시간당 검증 작업 한도에 도달했습니다.");
        String id="qv-"+UUID.randomUUID(); writes.createJob(user,id,album,null);
        db.update("INSERT INTO verification_job_runs(job_key,user_id,album_id,request_key,status) VALUES (?,?,?,?,'QUEUED')",id,user,album,request);
        return get(user,album,id);
    }
    public Run get(long user,long album,String key) {
        var rows=db.query("SELECT * FROM verification_job_runs WHERE user_id=? AND album_id=? AND job_key=?",this::row,user,album,key);
        if (rows.isEmpty()) throw missing(); return rows.get(0);
    }
    private Run row(java.sql.ResultSet rs,int index) throws java.sql.SQLException {
        return new Run(rs.getString("job_key"),rs.getLong("user_id"),rs.getLong("album_id"),rs.getString("status"),rs.getString("reason_code"),rs.getInt("rounds"),rs.getInt("calls"),(Long)rs.getObject("session_id"));
    }
    public boolean claim(String key) { return db.update("UPDATE verification_job_runs SET status='RUNNING',updated_at=CURRENT_TIMESTAMP WHERE job_key=? AND status='QUEUED' AND created_at>?",key,java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(300)))==1; }
    public void state(String key,String status,String reason,int rounds,int calls) {
        db.update("UPDATE verification_job_runs SET status=?,reason_code=?,rounds=?,calls=?,updated_at=CURRENT_TIMESTAMP WHERE job_key=? AND status IN ('QUEUED','RUNNING')",status,reason,rounds,calls,key);
    }
    public void payload(String key,GeminiQuestionGenerationClient.GeneratedQuestion question,String localReason) {
        var safe = new GeminiQuestionGenerationClient.GeneratedQuestion(question.content(),question.type(),question.difficulty(),question.options(),
                question.correctOptionIndex(),question.evidencePhotoIds(),question.displayPhotoIds(),question.verifiable(),
                VerificationStoredTextSanitizer.clean(question.referenceInformation(),1000),question.qualityScore());
        db.update("INSERT INTO verification_candidate_payloads(candidate_key,payload_json,local_reason) VALUES (?,?,?)",key,json(safe),localReason);
    }
    public GeminiQuestionGenerationClient.GeneratedQuestion payload(String key) {
        try { return mapper.readValue(db.queryForObject("SELECT payload_json FROM verification_candidate_payloads WHERE candidate_key=?",String.class,key),GeminiQuestionGenerationClient.GeneratedQuestion.class); }
        catch (java.io.IOException e) { throw new IllegalStateException("Invalid stored candidate"); }
    }
    public List<VerifiedQuestionSelector.Item> eligible(String key) {
        return db.query("SELECT c.candidate_key FROM question_verification_candidates c JOIN question_verification_jobs j ON j.id=c.job_id JOIN question_verification_attempts a ON a.candidate_id=c.id WHERE j.job_key=? AND a.status='PASS' AND a.attempt_number=(SELECT MAX(x.attempt_number) FROM question_verification_attempts x WHERE x.candidate_id=c.id)",
                (rs,n) -> new VerifiedQuestionSelector.Item(rs.getString(1),payload(rs.getString(1))),key);
    }
    public Progress progress(long user,long album,String key) {
        // A crashed/restarted worker cannot silently leave a job running forever or replay costly calls.
        db.update("UPDATE verification_job_runs SET status='FAILED',reason_code='WORKER_EXPIRED',updated_at=CURRENT_TIMESTAMP WHERE user_id=? AND album_id=? AND job_key=? AND status IN ('QUEUED','RUNNING') AND created_at<?",user,album,key,java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(300)));
        Run r=get(user,album,key); return new Progress(r.jobId(),r.status(),r.reason(),r.rounds(),r.calls(),r.sessionId(),
                VerifiedQuestionSelector.missing(VerifiedQuestionSelector.select(eligible(key))),!Set.of("QUEUED","RUNNING","SUCCEEDED").contains(r.status()));
    }
    public String snapshot(String candidate) {
        var list=db.queryForList("SELECT x.snapshot_hash FROM verification_attempt_contexts x WHERE x.candidate_key=? ORDER BY x.attempt_number DESC",String.class,candidate);
        return list.isEmpty()?null:list.get(0);
    }
    public String json(Object value) { try { return mapper.writeValueAsString(value); } catch (java.io.IOException e) { throw new IllegalArgumentException("Invalid verification payload"); } }
    public static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND,"VERIFICATION_NOT_FOUND","검증 작업을 찾을 수 없습니다."); }
}
