package com.konkuk.memory.dto.verification;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;

public final class VerificationPrivacyDtos {
    private VerificationPrivacyDtos() {}
    public enum DataScope { QUESTION_AND_OPTIONS, PHOTO_PIXELS, EXIF_DATETIME, KAKAO_REGION, USER_CONFIRMED_INFO }
    public record ConsentGrant(@NotBlank String version, @NotBlank String noticeHash,
                               @NotEmpty Set<@NotNull DataScope> scopes, @AssertTrue boolean accepted) {}
    public record ConsentView(Long id, String provider, String purpose, String version, String noticeHash,
                              Set<DataScope> scopes, Set<Long> photoIds, Instant grantedAt, Instant revokedAt, boolean active) {}
    public record ConsentPolicy(String provider, String purpose, String version, String noticeHash,
                                String notice, Set<DataScope> availableScopes, ConsentView consent) {}
    public record ConfirmationInput(@Min(0) int expectedRevision, LocalDate takenOn,
                                    @Size(max = 100) String region,
                                    @NotNull @Size(max = 3) List<@NotBlank @Size(max = 300) String> facts,
                                    @AssertTrue boolean confirmed) {}
    public record ConfirmationView(Long id, Long photoId, int revision, LocalDate takenOn, String region,
                                   List<String> facts, String contentHash, Instant confirmedAt, boolean withdrawn) {
        @Override public String toString() { return "ConfirmationView[REDACTED]"; }
    }
    public record ConfirmationState(long photoId, boolean registered, ConfirmationView latest) {}
}
