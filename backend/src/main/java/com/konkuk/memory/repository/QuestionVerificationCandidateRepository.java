package com.konkuk.memory.repository;

import com.konkuk.memory.entity.QuestionVerificationCandidate;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface QuestionVerificationCandidateRepository extends JpaRepository<QuestionVerificationCandidate, Long> {
    Optional<QuestionVerificationCandidate> findByCandidateKeyAndJob_User_Id(String key, Long userId);
    Page<QuestionVerificationCandidate> findByJob_Id(Long jobId, Pageable pageable);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from QuestionVerificationCandidate c where c.candidateKey=:key and c.job.user.id=:userId")
    Optional<QuestionVerificationCandidate> lockOwned(@Param("key") String key, @Param("userId") Long userId);
    long countByJob_Id(Long jobId);
    long countByJob_IdAndQuestionType(Long jobId, com.konkuk.memory.dto.verification.VerificationQuestionType type);
}
