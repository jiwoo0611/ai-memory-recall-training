package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.entity.Question;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.PreparationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class VerificationTrainingGuard {
    private final QuestionVerificationProperties properties;
    private final VerificationPipelineStore store;
    private final QuestionVerificationEvidenceService evidence;
    private final QuestionVerificationResources resources;
    private final JdbcTemplate db;
    public VerificationTrainingGuard(QuestionVerificationProperties properties,VerificationPipelineStore store,
            QuestionVerificationEvidenceService evidence,QuestionVerificationResources resources,JdbcTemplate db) {
        this.properties=properties;this.store=store;this.evidence=evidence;this.resources=resources;this.db=db;
    }
    public long root(long session) {
        var roots=db.queryForList("SELECT source_session_id FROM verification_retrain_links WHERE target_session_id=?",Long.class,session);
        return roots.isEmpty()?session:roots.get(0);
    }
    public Long requireRetrain(long user,long session,List<Question> originals) {
        if(!properties.enabled() || originals.stream().allMatch(q -> q.getFormat()==Question.Format.FREE_TEXT))return null;
        if(originals.stream().anyMatch(q -> q.getFormat()!=Question.Format.MULTIPLE_CHOICE))throw VerifiedTrainingPublicationService.blocked("VERIFIED_RETRAIN_REQUIRED");
        long root=root(session);
        db.queryForList("SELECT a.id FROM albums a JOIN photos p ON p.album_id=a.id JOIN training_sessions s ON s.photo_id=p.id WHERE s.id=? AND a.user_id=? FOR UPDATE",session,user);
        var keys=db.queryForList("SELECT job_key FROM question_verification_jobs WHERE user_id=? AND training_session_id=?",String.class,user,root);
        if(keys.size()!=1)throw VerifiedTrainingPublicationService.blocked("VERIFIED_RETRAIN_REQUIRED");
        var eligible=store.eligible(keys.get(0));
        if(eligible.size()<10 || originals.size()!=10)throw VerifiedTrainingPublicationService.blocked("VERIFIED_RETRAIN_REQUIRED");
        for(var q:originals) {
            var match=eligible.stream().filter(i -> i.question().content().equals(q.getContent()) && store.json(i.question().options()).equals(q.getOptionsJson())
                    && ("{\"correctOptionIndex\":"+i.question().correctOptionIndex()+"}").equals(q.getAnswerKey())).findFirst();
            if(match.isEmpty())throw VerifiedTrainingPublicationService.blocked("VERIFIED_RETRAIN_REQUIRED");
            var item=match.get();
            Integer current=db.queryForObject("SELECT COUNT(*) FROM question_verification_attempts a JOIN question_verification_candidates c ON c.id=a.candidate_id WHERE c.candidate_key=? AND a.status='PASS' AND a.criteria_version=? AND a.requested_model=? AND a.attempt_number=(SELECT MAX(x.attempt_number) FROM question_verification_attempts x WHERE x.candidate_id=c.id)",Integer.class,item.id(),resources.version(),properties.model());
            var fresh=evidence.prepare(user,item.id(),VerifiedTrainingPublicationService.selection(item.question()));
            if(current==null||current!=1||fresh.status()!=PreparationStatus.READY||!Objects.equals(store.snapshot(item.id()),fresh.prepared().snapshotHash()))
                throw VerifiedTrainingPublicationService.blocked("VERIFIED_RETRAIN_REQUIRED");
        }
        return root;
    }
    public void link(long root,long target) {db.update("INSERT INTO verification_retrain_links(source_session_id,target_session_id) VALUES (?,?)",root,target);}
}
