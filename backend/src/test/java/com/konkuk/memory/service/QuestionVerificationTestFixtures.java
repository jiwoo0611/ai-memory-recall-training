package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.konkuk.memory.dto.verification.*;
import java.util.List;
import static com.konkuk.memory.dto.verification.QuestionVerificationRequest.*;

final class QuestionVerificationTestFixtures {
    static final ObjectMapper MAPPER = new ObjectMapper();
    static QuestionVerificationRequest request(VerificationQuestionType type, VerificationEvidenceType evidenceType) {
        var evidence = switch (evidenceType) {
            case IMAGE -> new Evidence("e1", evidenceType, Source.ORIGINAL_PHOTO, "photo:1:revision:1", null,
                    new PreparedImage("image/png", java.util.Base64.getDecoder().decode(
                            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jZuoAAAAASUVORK5CYII=")));
            case METADATA -> new Evidence("e1", evidenceType, Source.EXIF, "photo:1:exif:1", "place: park", null);
            case USER_CONFIRMED -> new Evidence("e1", evidenceType, Source.USER_CONFIRMED, "confirmation:1:revision:1", "place: park", null);
        };
        return new QuestionVerificationRequest("candidate-1", type, "Which place is supported?",
                List.of("park", "school", "beach", "home"), List.of(evidence));
    }
    static ObjectNode assessment(QuestionVerificationRequest request) {
        ObjectNode a = MAPPER.createObjectNode();
        a.put("candidateId", request.candidateId()); a.put("questionType", request.questionType().name());
        a.put("relevanceScore", 5); a.put("premiseValid", true); a.putArray("supportedOptionIndices").add(0);
        var options = a.putArray("optionAssessments");
        for (int i = 0; i < 4; i++) options.addObject().put("index", i).put("verdict", i == 0 ? "SUPPORTED" : "CONTRADICTED").put("reason", "Evidence assessment");
        a.put("answerUnique", true); var refs = a.putArray("evidenceReferences");
        var evidence = request.evidence().get(0);
        for (String scope : List.of("PREMISE", "OPTION", "OPTION", "OPTION", "OPTION")) {
            var ref = refs.addObject().put("evidenceId", "e1").put("evidenceType", evidence.type().name()).put("scope", scope);
            if (scope.equals("PREMISE")) ref.putNull("optionIndex"); else ref.put("optionIndex", refs.size() - 2);
            ref.put("quote", evidence.type() == VerificationEvidenceType.IMAGE ? "" : "park").put("observation", "Supplied evidence supports the claim");
        }
        a.put("contradiction", false); a.put("unsupportedAssertion", false); a.put("reason", "Grounded in supplied evidence");
        return a;
    }
    static ObjectNode envelope(String output) {
        var e = MAPPER.createObjectNode().put("id", "resp_mock").put("model", "mock-vision-snapshot").put("status", "completed");
        e.putArray("output").addObject().put("type", "message").put("role", "assistant").put("status", "completed")
                .putArray("content").addObject().put("type", "output_text").put("text", output);
        return e;
    }
}
