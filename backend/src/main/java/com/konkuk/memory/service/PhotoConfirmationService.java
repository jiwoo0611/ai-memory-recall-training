package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.VerificationEvidenceRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Pre-generation verification facts only; never reads or writes delayed_recall_facts or legacy confirmed fields. */
@Service @Transactional(readOnly = true)
public class PhotoConfirmationService {
    private final VerificationEvidenceRepository repository;
    private final VerificationOwnershipService ownership;
    public PhotoConfirmationService(VerificationEvidenceRepository repository, VerificationOwnershipService ownership) { this.repository = repository; this.ownership = ownership; }
    public ConfirmationView get(long user, long album, long photo) {
        ownership.photo(user, album, photo); return repository.confirmation(photo).orElse(null);
    }
    @Transactional
    public ConfirmationView confirm(long user, long album, long photo, ConfirmationInput input) {
        if (!repository.lockOwnedAlbum(user, album)) throw VerificationOwnershipService.missing();
        ownership.photo(user, album, photo);
        if (input == null || !input.confirmed() || input.facts() == null || input.facts().size() > 3 || input.expectedRevision() < 0) throw invalid();
        List<String> facts = input.facts().stream().map(f -> text(f, 300, false)).toList();
        String region = text(input.region(), 100, true);
        if (new HashSet<>(facts).size() != facts.size() || (facts.isEmpty() && input.takenOn() == null && region == null)) throw invalid();
        return append(user, photo, input.expectedRevision(), input.takenOn(), region, facts, false);
    }
    @Transactional
    public ConfirmationView withdraw(long user, long album, long photo, int expectedRevision) {
        if (!repository.lockOwnedAlbum(user, album)) throw VerificationOwnershipService.missing();
        ownership.photo(user, album, photo);
        return append(user, photo, expectedRevision, null, null, List.of(), true);
    }
    private ConfirmationView append(long user, long photo, int expected, java.time.LocalDate date, String region, List<String> facts, boolean withdrawn) {
        int current = repository.confirmation(photo).map(ConfirmationView::revision).orElse(0);
        if (expected < 0 || expected != current) throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_CONFIRMATION_STALE", "최신 확인 정보 리비전을 다시 조회하세요.");
        return repository.insertConfirmation(user, photo, current + 1, date, region, facts,
                contentHash(repository, user, photo, current + 1, date, region, facts, withdrawn), withdrawn);
    }
    static String contentHash(VerificationEvidenceRepository repository, long user, long photo, int revision,
            java.time.LocalDate date, String region, List<String> facts, boolean withdrawn) {
        var value = new LinkedHashMap<String, Object>();
        value.put("photoId", photo); value.put("userId", user); value.put("revision", revision);
        value.put("takenOn", date == null ? null : date.toString()); value.put("region", region); value.put("facts", facts); value.put("withdrawn", withdrawn);
        return VerificationHash.sha256(repository.json(value));
    }
    private static String text(String text, int max, boolean nullable) {
        if (text == null || text.isBlank()) { if (nullable) return null; throw invalid(); }
        String value = text.strip();
        if (value.length() > max || value.contains("\n") || value.contains("\r") || VerificationStoredTextSanitizer.unsafe(value)
                || value.matches("(?is).*(?:https?://|file:|plugin:).*")) throw invalid();
        return value;
    }
    private static ApiException invalid() { return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_CONFIRMATION", "직접 확인한 날짜·지역 또는 사실을 제한된 형식으로 입력하세요."); }
}
