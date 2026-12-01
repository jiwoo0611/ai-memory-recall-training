package com.konkuk.memory.dto.verification;

import java.util.List;

public final class VerificationEvidenceDtos {
    private VerificationEvidenceDtos() {}
    public enum PreparationStatus { READY, INVALID_INPUT, OWNERSHIP_MISMATCH, CONSENT_REQUIRED, CONSENT_SCOPE_DENIED,
        INSUFFICIENT_EVIDENCE, EVIDENCE_STALE, METADATA_UNTRUSTED, IMAGE_READ_FAILED, IMAGE_INVALID, IMAGE_TOO_LARGE, PREPARATION_ERROR }
    /** Hints can only require a revision match, never supply authoritative source data. */
    public record PhotoSelection(Long photoId, String expectedPhotoRevision, Integer expectedConfirmationRevision) {}
    public record EvidenceTrace(String evidenceId, long photoId, Long sourceRecordId, String revision,
                                String precision, String originalHash, String preparedHash, String preparationVersion) {}
    public record DeterministicCheck(String status, String field, List<Integer> supportedOptionIndices) {}
    public record PreparedEvidence(QuestionVerificationRequest request, long consentId, String consentVersion,
                                   String snapshotHash, List<PhotoSelection> selection, List<EvidenceTrace> traces,
                                   DeterministicCheck deterministicCheck) {
        public PreparedEvidence { selection = List.copyOf(selection); traces = List.copyOf(traces); }
        @Override public String toString() { return "PreparedEvidence[REDACTED]"; }
    }
    public record PreparationResult(PreparationStatus status, PreparedEvidence prepared) {
        public static PreparationResult blocked(PreparationStatus status) { return new PreparationResult(status, null); }
    }
}
