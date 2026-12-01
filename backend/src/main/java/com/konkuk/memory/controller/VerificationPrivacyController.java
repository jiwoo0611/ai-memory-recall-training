package com.konkuk.memory.controller;

import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.service.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/albums/{albumId}")
public class VerificationPrivacyController {
    private final AiProcessingConsentService consents;
    private final PhotoConfirmationService confirmations;
    public VerificationPrivacyController(AiProcessingConsentService consents, PhotoConfirmationService confirmations) { this.consents = consents; this.confirmations = confirmations; }
    @GetMapping("/verification-consent")
    public ConsentPolicy get(@AuthenticationPrincipal Jwt jwt, @PathVariable long albumId) { return consents.get(Long.parseLong(jwt.getSubject()), albumId); }
    @PostMapping("/verification-consent")
    public ConsentView grant(@AuthenticationPrincipal Jwt jwt, @PathVariable long albumId, @Valid @RequestBody ConsentGrant request) {
        return consents.grant(Long.parseLong(jwt.getSubject()), albumId, request);
    }
    @DeleteMapping("/verification-consent/{consentId}")
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable long albumId, @PathVariable long consentId) {
        consents.revoke(Long.parseLong(jwt.getSubject()), albumId, consentId); return ResponseEntity.noContent().build();
    }
    @GetMapping("/photos/{photoId}/verification-confirmation")
    public ConfirmationState confirmation(@AuthenticationPrincipal Jwt jwt, @PathVariable long albumId, @PathVariable long photoId) {
        var latest = confirmations.get(Long.parseLong(jwt.getSubject()), albumId, photoId);
        return new ConfirmationState(photoId, latest != null, latest);
    }
    @PutMapping("/photos/{photoId}/verification-confirmation")
    public ConfirmationView confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable long albumId, @PathVariable long photoId,
            @Valid @RequestBody ConfirmationInput input) { return confirmations.confirm(Long.parseLong(jwt.getSubject()), albumId, photoId, input); }
    @DeleteMapping("/photos/{photoId}/verification-confirmation")
    public ConfirmationView withdraw(@AuthenticationPrincipal Jwt jwt, @PathVariable long albumId, @PathVariable long photoId,
            @RequestParam int expectedRevision) { return confirmations.withdraw(Long.parseLong(jwt.getSubject()), albumId, photoId, expectedRevision); }
}
