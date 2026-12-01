package com.konkuk.memory.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.repository.VerificationEvidenceRepository;
import com.konkuk.memory.exception.ApiException;
import org.springframework.stereotype.Service;
import java.util.*;
import static com.konkuk.memory.dto.verification.QuestionVerificationRequest.*;
import static com.konkuk.memory.dto.verification.VerificationEvidenceDtos.PreparationStatus.*;

/** Prepares a request only. No AI client, generator, result persistence or HTTP endpoint is invoked. */
@Service
public class QuestionVerificationEvidenceService {
    private final VerificationEvidenceCatalog catalog;
    private final AiProcessingConsentService consents;
    private final PhotoQueryService photos;
    private final FileStorageService storage;
    private final VerificationImagePreparer images;
    private final VerificationDeterministicMetadataPolicy deterministic;
    private final VerificationEvidenceRepository repository;
    private final ObjectMapper mapper;
    public QuestionVerificationEvidenceService(VerificationEvidenceCatalog catalog, AiProcessingConsentService consents,
            PhotoQueryService photos, FileStorageService storage, VerificationImagePreparer images,
            VerificationDeterministicMetadataPolicy deterministic, VerificationEvidenceRepository repository, ObjectMapper mapper) {
        this.catalog = catalog; this.consents = consents; this.photos = photos; this.storage = storage; this.images = images;
        this.deterministic = deterministic; this.repository = repository; this.mapper = mapper;
    }
    public PreparationResult prepare(long user, String candidateId, List<PhotoSelection> selection) {
        try {
            validateSelection(selection);
            // Complete every ownership check before reading any original file.
            var source = catalog.load(user, candidateId, selection);
            var consent = consents.requireActive(user, source.albumId());
            if (!consent.photoIds().containsAll(source.photos().stream().map(VerificationEvidenceCatalog.PhotoSource::id).toList())) return PreparationResult.blocked(CONSENT_SCOPE_DENIED);
            boolean permitted = switch (source.questionType()) {
                case PHOTO_DIRECT -> consent.scopes().contains(DataScope.PHOTO_PIXELS);
                case METADATA -> consent.scopes().contains(DataScope.EXIF_DATETIME) || consent.scopes().contains(DataScope.KAKAO_REGION);
                case RECALL_GUIDED -> consent.scopes().contains(DataScope.USER_CONFIRMED_INFO);
            };
            if (!permitted) return PreparationResult.blocked(CONSENT_SCOPE_DENIED);
            List<String> options = mapper.readValue(source.optionsJson(), new TypeReference<List<String>>() {});
            if (unsafe(source.question()) || options.stream().anyMatch(QuestionVerificationEvidenceService::unsafe)) return PreparationResult.blocked(INVALID_INPUT);
            List<Evidence> evidence = new ArrayList<>(); List<EvidenceTrace> traces = new ArrayList<>();
            Map<String, String> facts = new HashMap<>();
            for (int index = 0; index < source.photos().size(); index++) {
                var photo = source.photos().get(index); var hint = selection.get(index);
                if (hint.expectedPhotoRevision() != null && !hint.expectedPhotoRevision().equals(photo.revision())
                        || hint.expectedConfirmationRevision() != null && !Objects.equals(hint.expectedConfirmationRevision(), photo.confirmation() == null ? 0 : photo.confirmation().revision()))
                    return PreparationResult.blocked(EVIDENCE_STALE);
                if (source.questionType() == VerificationQuestionType.RECALL_GUIDED) {
                    var confirmed = photo.confirmation();
                    if (confirmed == null || confirmed.withdrawn() || confirmed.facts().isEmpty() && confirmed.takenOn() == null && confirmed.region() == null)
                        return PreparationResult.blocked(INSUFFICIENT_EVIDENCE);
                    if (!confirmed.contentHash().equals(PhotoConfirmationService.contentHash(repository, user, photo.id(), confirmed.revision(),
                            confirmed.takenOn(), confirmed.region(), confirmed.facts(), confirmed.withdrawn()))) return PreparationResult.blocked(EVIDENCE_STALE);
                    if (confirmed.facts().stream().anyMatch(QuestionVerificationEvidenceService::unsafe) || unsafe(confirmed.region())) return PreparationResult.blocked(INVALID_INPUT);
                    var value = new LinkedHashMap<String, Object>();
                    value.put("kind", "USER_DECLARED"); value.put("precision", "USER_DECLARED_ONLY");
                    value.put("takenOn", confirmed.takenOn() == null ? null : confirmed.takenOn().toString()); value.put("region", confirmed.region()); value.put("facts", confirmed.facts());
                    String id = "confirmation-" + confirmed.id();
                    evidence.add(new Evidence(id, VerificationEvidenceType.USER_CONFIRMED, Source.USER_CONFIRMED,
                            "p:" + photo.id() + ":c:" + confirmed.id() + ":r:" + confirmed.revision() + ":h:" + confirmed.contentHash(), repository.json(value), null));
                    traces.add(new EvidenceTrace(id, photo.id(), confirmed.id(), Integer.toString(confirmed.revision()), "USER_DECLARED_ONLY", null, null, "confirmation-v1"));
                    if (confirmed.takenOn() != null) facts.put("CONFIRMED_DATE", confirmed.takenOn().toString());
                    continue;
                }
                if (photo.size() > VerificationImagePreparer.MAX_ORIGINAL_BYTES) return PreparationResult.blocked(IMAGE_TOO_LARGE);
                var file = photos.getPhotoFile(user, source.albumId(), photo.id());
                var image = images.prepare(storage.loadBounded(file.storageKey(), VerificationImagePreparer.MAX_ORIGINAL_BYTES), file.contentType());
                if (source.questionType() == VerificationQuestionType.PHOTO_DIRECT) {
                    String id = "image-" + photo.id();
                    evidence.add(new Evidence(id, VerificationEvidenceType.IMAGE, Source.ORIGINAL_PHOTO,
                            "p:" + photo.id() + ":o:" + image.originalHash() + ":d:" + image.preparedHash() + ":v:vi1", null, image.image()));
                    traces.add(new EvidenceTrace(id, photo.id(), photo.id(), image.originalHash(), "RESAMPLED_PIXELS", image.originalHash(), image.preparedHash(), VerificationImagePreparer.VERSION));
                } else {
                    int before = evidence.size(); boolean untrusted = false;
                    if (consent.scopes().contains(DataScope.EXIF_DATETIME) && (photo.takenAt() != null || image.exifTakenAt() != null)) {
                        var provenance = photo.metadata();
                        boolean captured = provenance != null && VerificationPhotoMetadataRecorder.VERSION.equals(provenance.extractorVersion())
                                && image.originalHash().equals(provenance.originalHash()) && Objects.equals(image.exifTakenAt(), provenance.exifTakenAt())
                                && Objects.equals(photo.takenAt() == null ? null : VerificationHash.sha256(photo.takenAt().toString()), provenance.legacyTakenAtHash());
                        if (image.exifTakenAt() != null && (captured || provenance == null && image.exifTakenAt().equals(photo.takenAt()))) {
                            String id = "exif-date-" + photo.id();
                            String value = repository.json(Map.of("field", "EXIF_DATETIME_ORIGINAL", "value", image.exifTakenAt().toString(), "precision", "LOCAL_SECOND", "timezone", "UNKNOWN"));
                            evidence.add(new Evidence(id, VerificationEvidenceType.METADATA, Source.EXIF,
                                    "p:" + photo.id() + ":exif:o:" + image.originalHash() + ":h:" + VerificationHash.sha256(value), value, null));
                            traces.add(new EvidenceTrace(id, photo.id(), photo.id(), photo.revision(), "LOCAL_SECOND_TZ_UNKNOWN", image.originalHash(), null, "exif-v1"));
                            facts.put("EXIF_DATE", image.exifTakenAt().toLocalDate().toString());
                        } else untrusted = true;
                    }
                    if (consent.scopes().contains(DataScope.KAKAO_REGION) && photo.location() != null) {
                        var provenance = photo.metadata();
                        if (provenance != null && "KAKAO_REGION".equals(provenance.locationSource()) && "REGION_1DEPTH".equals(provenance.precision())
                                && VerificationPhotoMetadataRecorder.VERSION.equals(provenance.extractorVersion()) && image.originalHash().equals(provenance.originalHash())
                                && VerificationHash.sha256(photo.location()).equals(provenance.locationHash()) && !unsafe(photo.location())) {
                            String id = "kakao-region-" + photo.id();
                            String value = repository.json(Map.of("field", "KAKAO_REGION", "value", photo.location(), "precision", "REGION_1DEPTH", "notExactAddress", true));
                            evidence.add(new Evidence(id, VerificationEvidenceType.METADATA, Source.KAKAO_DERIVED,
                                    "p:" + photo.id() + ":k:v:um1:o:" + image.originalHash() + ":h:" + provenance.locationHash(), value, null));
                            traces.add(new EvidenceTrace(id, photo.id(), photo.id(), provenance.originalHash(), "REGION_1DEPTH", image.originalHash(), null, provenance.extractorVersion()));
                            facts.put("KAKAO_REGION", photo.location());
                        } else untrusted = true; // Legacy labels and precise GPS are never relabelled as Kakao facts.
                    }
                    if (evidence.size() == before) return PreparationResult.blocked(untrusted ? METADATA_UNTRUSTED : INSUFFICIENT_EVIDENCE);
                }
            }
            var request = new QuestionVerificationRequest(source.candidateId(), source.questionType(), source.question(), options, evidence);
            var check = deterministic.assess(source.question(), options, source.photos().size() == 1 ? facts : Map.of());
            if (check.status().equals("INSUFFICIENT_EVIDENCE")) return PreparationResult.blocked(INSUFFICIENT_EVIDENCE);
            // Check fresh committed DB/consent state again after expensive image processing.
            var current = catalog.load(user, candidateId, selection);
            if (!current.revision().equals(source.revision())) return PreparationResult.blocked(EVIDENCE_STALE);
            var finalConsent = consents.requireActive(user, source.albumId());
            if (!finalConsent.id().equals(consent.id())) return PreparationResult.blocked(EVIDENCE_STALE);
            String hash = snapshotHash(request, consent, source.revision(), traces, check);
            return new PreparationResult(READY, new PreparedEvidence(request, consent.id(), consent.version(), hash, selection, traces, check));
        } catch (ApiException e) {
            return PreparationResult.blocked(e.getStatus().value() == 404 ? OWNERSHIP_MISMATCH : CONSENT_REQUIRED);
        } catch (FileStorageService.StoredFileTooLargeException e) { return PreparationResult.blocked(IMAGE_TOO_LARGE); }
        catch (VerificationImagePreparer.PreparationException e) { return PreparationResult.blocked(e.status()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { return PreparationResult.blocked(INVALID_INPUT); }
        catch (java.io.IOException e) { return PreparationResult.blocked(IMAGE_READ_FAILED); }
        catch (IllegalArgumentException e) { return PreparationResult.blocked(INVALID_INPUT); }
        catch (RuntimeException e) { return PreparationResult.blocked(PREPARATION_ERROR); }
    }
    /** Rebuilds from authoritative sources and returns the NEW request, never a caller-supplied body. */
    public PreparationResult revalidate(long user, PreparedEvidence previous) {
        if (previous == null || previous.request() == null) return PreparationResult.blocked(INVALID_INPUT);
        var fresh = prepare(user, previous.request().candidateId(), previous.selection());
        if (fresh.status() != READY) return fresh;
        return fresh.prepared().snapshotHash().equals(previous.snapshotHash()) ? fresh : PreparationResult.blocked(EVIDENCE_STALE);
    }
    private String snapshotHash(QuestionVerificationRequest request, ConsentView consent, String revision, List<EvidenceTrace> traces, DeterministicCheck check) {
        List<Object> fields = new ArrayList<>();
        Collections.addAll(fields, request.candidateId(), request.questionType(), request.question(), request.options(), consent.id(), consent.version(), consent.noticeHash(), revision, traces, check);
        for (var e : request.evidence()) fields.add(Arrays.asList(e.id(), e.type(), e.source(), e.sourceReference(), e.value(), e.image() == null ? null : VerificationHash.sha256(e.image().bytes())));
        return VerificationHash.sha256(repository.json(fields));
    }
    private static boolean unsafe(String text) {
        return text != null && (VerificationStoredTextSanitizer.unsafe(text) || text.matches("(?is).*(?:https?://|file:|plugin:|/api/albums/).*"));
    }
    private static void validateSelection(List<PhotoSelection> selection) {
        if (selection == null || selection.isEmpty() || selection.size() > 4) throw new IllegalArgumentException();
        Set<Long> ids = new HashSet<>();
        for (var s : selection) if (s == null || s.photoId() == null || s.photoId() <= 0 || !ids.add(s.photoId())
                || s.expectedPhotoRevision() != null && !s.expectedPhotoRevision().matches("[0-9a-f]{64}")
                || s.expectedConfirmationRevision() != null && s.expectedConfirmationRevision() < 0) throw new IllegalArgumentException();
    }
}
