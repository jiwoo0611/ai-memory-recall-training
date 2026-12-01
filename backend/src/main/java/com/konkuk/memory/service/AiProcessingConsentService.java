package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.VerificationEvidenceRepository;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class AiProcessingConsentService {
    public static final String VERSION = "openai-grounding-2026-11-v1";
    private final VerificationEvidenceRepository repository;
    private final VerificationOwnershipService ownership;
    private final String notice;
    private final String noticeHash;
    public AiProcessingConsentService(VerificationEvidenceRepository repository, VerificationOwnershipService ownership) {
        this.repository = repository; this.ownership = ownership;
        try (var in = new ClassPathResource("ai/question-verification/openai-consent-v1.txt").getInputStream()) {
            notice = new String(in.readAllBytes(), StandardCharsets.UTF_8); noticeHash = VerificationHash.sha256(notice);
        } catch (java.io.IOException e) { throw new IllegalStateException("Missing OpenAI consent notice"); }
    }
    @Transactional(readOnly = true)
    public ConsentPolicy get(long user, long album) {
        ownership.album(user, album);
        return new ConsentPolicy("OPENAI", "QUESTION_GROUNDING", VERSION, noticeHash, notice,
                Set.of(DataScope.values()), repository.consent(user, album).map(this::currentView).orElse(null));
    }
    @Transactional
    public ConsentView grant(long user, long album, ConsentGrant request) {
        if (!repository.lockOwnedAlbum(user, album)) throw VerificationOwnershipService.missing();
        if (request == null || !request.accepted() || !VERSION.equals(request.version()) || !noticeHash.equals(request.noticeHash())
                || request.scopes() == null || request.scopes().stream().anyMatch(Objects::isNull) || request.scopes().size() < 2
                || !request.scopes().contains(DataScope.QUESTION_AND_OPTIONS))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_CONSENT", "고지 버전과 전송 범위를 확인하고 명시적으로 동의하세요.");
        var photos = repository.ownedPhotoIds(user, album);
        if (photos.size() > 1000) throw new ApiException(HttpStatus.BAD_REQUEST, "VERIFICATION_CONSENT_SCOPE_TOO_LARGE", "앨범의 검증 동의 범위는 최대 1000장입니다.");
        repository.insertConsent(user, album, VERSION, noticeHash, request.scopes(), photos);
        return currentView(repository.consent(user, album).orElseThrow());
    }
    @Transactional
    public void revoke(long user, long album, long id) {
        if (!repository.lockOwnedAlbum(user, album) || !repository.revokeConsent(user, album, id)) throw VerificationOwnershipService.missing();
    }
    /** Fresh committed read on every call, including after image preparation. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public ConsentView requireActive(long user, long album) {
        ownership.album(user, album);
        var consent = repository.consent(user, album).map(this::currentView).orElse(null);
        if (consent == null || !consent.active() || !consent.scopes().contains(DataScope.QUESTION_AND_OPTIONS))
            throw new ApiException(HttpStatus.FORBIDDEN, "VERIFICATION_CONSENT_REQUIRED", "OpenAI 추가 검증 동의가 필요합니다.");
        return consent;
    }
    private ConsentView currentView(ConsentView c) {
        boolean active = c.active() && "OPENAI".equals(c.provider()) && "QUESTION_GROUNDING".equals(c.purpose())
                && VERSION.equals(c.version()) && noticeHash.equals(c.noticeHash());
        return new ConsentView(c.id(), c.provider(), c.purpose(), c.version(), c.noticeHash(), c.scopes(), c.photoIds(), c.grantedAt(), c.revokedAt(), active);
    }
}
