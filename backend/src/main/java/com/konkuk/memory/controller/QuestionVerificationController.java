package com.konkuk.memory.controller;

import com.konkuk.memory.dto.verification.VerificationHistoryDtos.*;
import com.konkuk.memory.service.QuestionVerificationQueryService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Read-only, authenticated API. Creation/evaluation/selection are trusted internal operations. */
@RestController
@RequestMapping("/api/users/me/question-verification")
public class QuestionVerificationController {
    private final QuestionVerificationQueryService service;
    public QuestionVerificationController(QuestionVerificationQueryService service) { this.service = service; }
    @GetMapping("/jobs/{jobId}/candidates")
    public PageView<CandidateView> list(@AuthenticationPrincipal Jwt jwt, @PathVariable String jobId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.list(Long.valueOf(jwt.getSubject()), jobId, page, size);
    }
    @GetMapping("/candidates/{candidateId}")
    public CandidateView get(@AuthenticationPrincipal Jwt jwt, @PathVariable String candidateId) {
        return service.get(Long.valueOf(jwt.getSubject()), candidateId);
    }
    @GetMapping("/candidates/{candidateId}/attempts")
    public PageView<AttemptView> history(@AuthenticationPrincipal Jwt jwt, @PathVariable String candidateId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.history(Long.valueOf(jwt.getSubject()), candidateId, page, size);
    }
    @GetMapping("/jobs/{jobId}/statistics")
    public Statistics statistics(@AuthenticationPrincipal Jwt jwt, @PathVariable String jobId) {
        return service.statistics(Long.valueOf(jwt.getSubject()), jobId);
    }
}
