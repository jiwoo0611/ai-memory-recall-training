package com.konkuk.memory.dto.verification;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Server-internal input. The proposed correct answer and qualityScore are never included. */
public record QuestionVerificationRequest(
        String candidateId, VerificationQuestionType questionType,
        String question, List<String> options, List<Evidence> evidence) {

    public enum Source { ORIGINAL_PHOTO, EXIF, KAKAO_DERIVED, USER_CONFIRMED }

    /** Bytes must be prepared from an authorized original by the caller, not fetched from a URL. */
    public record PreparedImage(String contentType, byte[] bytes) {
        public PreparedImage {
            if (bytes == null || bytes.length == 0 || bytes.length > 2_000_000)
                throw new IllegalArgumentException("Prepared image must be 1..2000000 bytes");
            boolean png = bytes.length >= 8 && (bytes[0] & 255) == 137 && bytes[1] == 80
                    && bytes[2] == 78 && bytes[3] == 71 && bytes[4] == 13 && bytes[5] == 10
                    && bytes[6] == 26 && bytes[7] == 10;
            boolean jpeg = bytes.length >= 3 && (bytes[0] & 255) == 255
                    && (bytes[1] & 255) == 216 && (bytes[2] & 255) == 255;
            if (!("image/png".equals(contentType) && png)
                    && !("image/jpeg".equals(contentType) && jpeg))
                throw new IllegalArgumentException("Prepared image must match PNG/JPEG signature");
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public String toString() { return "PreparedImage[REDACTED]"; }
    }

    /** sourceReference identifies a source record/revision; it must not contain credentials. */
    public record Evidence(String id, VerificationEvidenceType type, Source source,
                           String sourceReference, String value, PreparedImage image) {
        public Evidence {
            requireText(id, 100); requireText(sourceReference, 200);
            if (type == null || source == null) throw new IllegalArgumentException("Missing provenance");
            boolean valid = switch (type) {
                case IMAGE -> source == Source.ORIGINAL_PHOTO && image != null && value == null;
                case METADATA -> (source == Source.EXIF || source == Source.KAKAO_DERIVED) && image == null;
                case USER_CONFIRMED -> source == Source.USER_CONFIRMED && image == null;
            };
            if (!valid) throw new IllegalArgumentException("Evidence source/type mismatch");
            if (type != VerificationEvidenceType.IMAGE) requireText(value, 2000);
        }
        @Override public String toString() { return "Evidence[REDACTED]"; }
    }

    public QuestionVerificationRequest {
        requireText(candidateId, 100); requireText(question, 500);
        if (questionType == null || options == null || options.size() != 4
                || evidence == null || evidence.size() > 24)
            throw new IllegalArgumentException("Expected category, four options and bounded evidence");
        options.forEach(option -> requireText(option, 200));
        if (new HashSet<>(options.stream().map(String::strip).toList()).size() != 4)
            throw new IllegalArgumentException("Options must be distinct");
        Set<String> ids = new HashSet<>();
        int images = 0;
        for (Evidence item : evidence) {
            if (item == null || !ids.add(item.id())) throw new IllegalArgumentException("Duplicate evidence id");
            if (item.image() != null) images++;
        }
        if (images > 4) throw new IllegalArgumentException("At most four images per candidate");
        options = List.copyOf(options); evidence = List.copyOf(evidence);
    }
    private static void requireText(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max)
            throw new IllegalArgumentException("Missing or oversized verification input");
    }
    @Override public String toString() { return "QuestionVerificationRequest[REDACTED]"; }
}
