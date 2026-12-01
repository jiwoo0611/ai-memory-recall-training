package com.konkuk.memory.repository;

import com.konkuk.memory.entity.QuestionVerificationJob;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface QuestionVerificationJobRepository extends JpaRepository<QuestionVerificationJob, Long> {
    Optional<QuestionVerificationJob> findByJobKeyAndUser_Id(String key, Long userId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from QuestionVerificationJob j where j.jobKey=:key and j.user.id=:userId")
    Optional<QuestionVerificationJob> lockOwned(@Param("key") String key, @Param("userId") Long userId);
}
