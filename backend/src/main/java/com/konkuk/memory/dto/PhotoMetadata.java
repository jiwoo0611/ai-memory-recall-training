package com.konkuk.memory.dto;

import java.time.LocalDateTime;

public record PhotoMetadata (
    LocalDateTime takenAt,
    String location,
    Integer orienation,
    VerificationProvenance verificationProvenance
){
    public PhotoMetadata(LocalDateTime takenAt, String location, Integer orientation) {
        this(takenAt, location, orientation, null);
    }
    public record VerificationProvenance(String originalHash, String locationSource, String locationPrecision, LocalDateTime exifLocalTakenAt) {}
}

