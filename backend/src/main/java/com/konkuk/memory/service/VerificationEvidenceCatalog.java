package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.LocalDateTime;
import java.util.*;

/** Returns immutable whitelisted snapshots; no lazy entity or Gemini field crosses this boundary. */
@Service
public class VerificationEvidenceCatalog {
    public record PhotoSource(long id, String declaredType, long size, LocalDateTime takenAt, String location,
                              String revision, ConfirmationView confirmation, VerificationEvidenceRepository.MetadataSource metadata) {
        @Override public String toString() { return "PhotoSource[REDACTED]"; }
    }
    public record Catalog(String candidateId, VerificationQuestionType questionType, String question, String optionsJson,
                          long albumId, List<PhotoSource> photos, String revision) {
        @Override public String toString() { return "Catalog[REDACTED]"; }
    }
    private final QuestionVerificationCandidateRepository candidates;
    private final VerificationOwnershipService ownership;
    private final VerificationEvidenceRepository evidence;
    public VerificationEvidenceCatalog(QuestionVerificationCandidateRepository candidates, VerificationOwnershipService ownership,
                                        VerificationEvidenceRepository evidence) { this.candidates = candidates; this.ownership = ownership; this.evidence = evidence; }
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Catalog load(long user, String candidateId, List<PhotoSelection> selection) {
        var candidate = candidates.findByCandidateKeyAndJob_User_Id(candidateId, user).orElseThrow(VerificationOwnershipService::missing);
        long album = candidate.getJob().getAlbum().getId(); ownership.album(user, album);
        List<PhotoSource> sources = new ArrayList<>();
        for (var hint : selection) {
            var photo = ownership.photo(user, album, hint.photoId());
            var metadata = evidence.metadata(photo.getId()).orElse(null);
            var confirmation = evidence.confirmation(photo.getId()).orElse(null);
            var fields = new ArrayList<Object>();
            Collections.addAll(fields, photo.getId(), user, album, photo.getStorageKey(), photo.getContentType(), photo.getSizeBytes(),
                    photo.getMetadataTakenAt() == null ? null : photo.getMetadataTakenAt().toString(), photo.getMetadataLocation(),
                    metadata, confirmation == null ? null : confirmation.id(), confirmation == null ? null : confirmation.contentHash());
            String revision = VerificationHash.sha256(evidence.json(fields));
            sources.add(new PhotoSource(photo.getId(), photo.getContentType(), photo.getSizeBytes(), photo.getMetadataTakenAt(), photo.getMetadataLocation(), revision, confirmation, metadata));
        }
        String revision = VerificationHash.sha256(evidence.json(sources.stream().map(PhotoSource::revision).toList()));
        return new Catalog(candidate.getCandidateKey(), candidate.getQuestionType(), candidate.getQuestionText(), candidate.getOptionsJson(), album, List.copyOf(sources), revision);
    }
}
