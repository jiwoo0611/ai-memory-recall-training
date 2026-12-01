package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import org.springframework.stereotype.Service;
import java.util.*;

/** Only production path to external verification. Generator answers never enter this boundary. */
@Service
public class QuestionVerificationDispatchService {
    private final QuestionVerificationEvidenceService evidence;
    private final QuestionVerificationClient client;
    private final QuestionVerificationPersistenceService writes;
    private final QuestionVerificationProperties properties;
    private final QuestionVerificationResources resources;
    public QuestionVerificationDispatchService(QuestionVerificationEvidenceService evidence, QuestionVerificationClient client,
            QuestionVerificationPersistenceService writes, QuestionVerificationProperties properties, QuestionVerificationResources resources) {
        this.evidence = evidence; this.client = client; this.writes = writes; this.properties = properties; this.resources = resources;
    }
    public record Outcome(PreparedEvidence prepared, String errorCode) {}
    public Outcome verify(long user, QuestionVerificationRequest candidate, List<PhotoSelection> selection) {
        if (!properties.enabled()) return unavailable(user, candidate, "DISABLED", null);
        if (properties.apiKey().isBlank() || properties.model().isBlank()) return unavailable(user, candidate, "NOT_CONFIGURED", null);
        var initial = evidence.prepare(user, candidate.candidateId(), selection);
        if (initial.status() != PreparationStatus.READY) return unavailable(user, candidate, initial.status().name(), null);
        var current = evidence.revalidate(user, initial.prepared());
        if (current.status() != PreparationStatus.READY) return unavailable(user, candidate, current.status().name(), initial.prepared());
        var prepared = current.prepared();
        QuestionVerificationClientResult result;
        try {
            result = VerificationSendAuthorization.with(prepared.request(),
                    () -> evidence.revalidate(user, prepared).status() == PreparationStatus.READY,
                    () -> client.verify(prepared.request()));
        } catch (RuntimeException ex) { result = QuestionVerificationClientResult.unavailable(properties.model(), resources.version(), "API_ERROR"); }
        // A withdrawal/change during the request must never authorize publication of its response.
        var after = evidence.revalidate(user, prepared);
        if (after.status() != PreparationStatus.READY) result = QuestionVerificationClientResult.unavailable(properties.model(), resources.version(), after.status().name());
        if (result == null) result = QuestionVerificationClientResult.unavailable(properties.model(), resources.version(), "INVALID_RESPONSE");
        writes.appendPreparedEvaluation(user, candidate.candidateId(), prepared.request(), result, prepared);
        return new Outcome(prepared, result.errorCode());
    }
    private Outcome unavailable(long user, QuestionVerificationRequest request, String code, PreparedEvidence snapshot) {
        writes.appendPreparedEvaluation(user, request.candidateId(), request,
                QuestionVerificationClientResult.unavailable(properties.model(), resources.version(), code), snapshot);
        return new Outcome(snapshot, code);
    }
}
