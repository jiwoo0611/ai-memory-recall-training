package com.konkuk.memory.service;

import com.konkuk.memory.dto.PhotoMetadata;
import com.konkuk.memory.entity.Photo;
import com.konkuk.memory.repository.VerificationEvidenceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VerificationPhotoMetadataRecorder {
    public static final String VERSION = "upload-metadata-v1";
    private final VerificationEvidenceRepository repository;
    public VerificationPhotoMetadataRecorder(VerificationEvidenceRepository repository) { this.repository = repository; }
    @Transactional
    public void capture(Photo photo, PhotoMetadata metadata) {
        var provenance = metadata.verificationProvenance();
        if (provenance == null) return; // Legacy extractor/test compatibility; never invent a source.
        if (!provenance.originalHash().matches("[0-9a-f]{64}") || !java.util.Objects.equals(photo.getMetadataLocation(), metadata.location()))
            throw new IllegalArgumentException("Invalid metadata provenance");
        repository.insertMetadata(new VerificationEvidenceRepository.MetadataSource(photo.getId(), provenance.originalHash(),
                provenance.locationSource(), metadata.location() == null ? null : VerificationHash.sha256(metadata.location()),
                provenance.locationPrecision(), VERSION, provenance.exifLocalTakenAt(),
                metadata.takenAt() == null ? null : VerificationHash.sha256(metadata.takenAt().toString())));
    }
}
