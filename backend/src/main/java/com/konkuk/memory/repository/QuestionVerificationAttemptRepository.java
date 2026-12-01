package com.konkuk.memory.repository;

import com.konkuk.memory.entity.QuestionVerificationAttempt;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.*;

public interface QuestionVerificationAttemptRepository extends JpaRepository<QuestionVerificationAttempt, Long> {
    Optional<QuestionVerificationAttempt> findFirstByCandidate_IdOrderByAttemptNumberDesc(Long candidateId);
    Page<QuestionVerificationAttempt> findByCandidate_Id(Long candidateId, Pageable pageable);
    @Query("select count(a) from QuestionVerificationAttempt a where a.candidate.job.id=:jobId")
    long countForJob(@Param("jobId") Long jobId);
    @Query("select a from QuestionVerificationAttempt a join fetch a.candidate c where c.job.id=:jobId " +
            "and not exists (select b.id from QuestionVerificationAttempt b where b.candidate=a.candidate and b.attemptNumber>a.attemptNumber)")
    List<QuestionVerificationAttempt> latestForJob(@Param("jobId") Long jobId);
}
