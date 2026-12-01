package com.konkuk.memory.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.konkuk.memory.dto.verification.*;
import java.util.*;
import static com.konkuk.memory.dto.verification.QuestionVerificationAssessment.*;

/** Strict structural and provenance validation; no coercion of provider values. */
public final class QuestionVerificationResponseValidator {
    private final ObjectMapper mapper;
    private final QuestionVerificationResources resources;
    public QuestionVerificationResponseValidator(ObjectMapper mapper, QuestionVerificationResources resources) {
        this.mapper = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.resources = resources;
    }
    public QuestionVerificationAssessment parse(String json, QuestionVerificationRequest request) throws Exception {
        JsonNode tree = mapper.readTree(json);
        validateSchema(tree, resources.schema());
        QuestionVerificationAssessment assessment = mapper.treeToValue(tree, QuestionVerificationAssessment.class);
        validate(assessment, request);
        return assessment;
    }
    public void validate(QuestionVerificationAssessment a, QuestionVerificationRequest request) {
        if (a == null) throw new IllegalArgumentException("Missing assessment");
        validateSchema(mapper.valueToTree(a), resources.schema());
        if (!request.candidateId().equals(a.candidateId()) || request.questionType() != a.questionType()) invalid();
        Set<Integer> supported = new HashSet<>(a.supportedOptionIndices());
        Set<Integer> options = new HashSet<>();
        Set<Integer> actual = new HashSet<>();
        for (OptionAssessment option : a.optionAssessments()) {
            if (!options.add(option.index())) invalid();
            if (option.verdict() == Verdict.SUPPORTED) actual.add(option.index());
        }
        boolean unique = supported.size() == 1 && a.optionAssessments().stream()
                .noneMatch(option -> option.verdict() == Verdict.UNKNOWN);
        if (options.size() != 4 || supported.size() != a.supportedOptionIndices().size()
                || !actual.equals(supported) || a.answerUnique() != unique) invalid();
        Map<String, QuestionVerificationRequest.Evidence> evidence = new HashMap<>();
        request.evidence().forEach(e -> evidence.put(e.id(), e));
        Set<String> references = new HashSet<>();
        for (EvidenceReference ref : a.evidenceReferences()) {
            var source = evidence.get(ref.evidenceId());
            if (source == null || source.type() != ref.evidenceType()) invalid();
            if ((ref.scope() == Scope.PREMISE) != (ref.optionIndex() == null)) invalid();
            if (!references.add(ref.evidenceId() + ":" + ref.scope() + ":" + ref.optionIndex())) invalid();
            if (source.type() == VerificationEvidenceType.IMAGE) {
                if (!ref.quote().isEmpty()) invalid();
            } else if (ref.quote().isBlank() || !source.value().contains(ref.quote())) invalid();
        }
    }
    // Implements precisely the small schema vocabulary used by this module (not a general JSON Schema engine).
    private void validateSchema(JsonNode value, JsonNode schema) {
        if (value == null) invalid();
        JsonNode type = schema.get("type");
        boolean valid = false;
        for (JsonNode t : type.isArray() ? type : mapper.createArrayNode().add(type.asText())) {
            valid |= switch (t.asText()) {
                case "object" -> value.isObject(); case "array" -> value.isArray();
                case "string" -> value.isTextual(); case "integer" -> value.isIntegralNumber() && value.canConvertToInt();
                case "boolean" -> value.isBoolean(); case "null" -> value.isNull(); default -> false;
            };
        }
        if (!valid) invalid();
        if (value.isNull()) return;
        if (schema.has("enum")) { boolean match = false; for (JsonNode e : schema.get("enum")) match |= e.equals(value); if (!match) invalid(); }
        if (value.isObject()) {
            JsonNode props = schema.required("properties");
            schema.required("required").forEach(n -> { if (!value.has(n.asText())) invalid(); });
            value.fieldNames().forEachRemaining(k -> { if (!props.has(k)) invalid(); validateSchema(value.get(k), props.get(k)); });
        }
        if (value.isArray()) {
            if (value.size() < schema.path("minItems").asInt(0) || value.size() > schema.path("maxItems").asInt(Integer.MAX_VALUE)) invalid();
            for (JsonNode item : value) validateSchema(item, schema.required("items"));
        }
        if (value.isTextual() && (value.textValue().length() < schema.path("minLength").asInt(0)
                || value.textValue().length() > schema.path("maxLength").asInt(Integer.MAX_VALUE)
                || (schema.path("minLength").asInt(0) > 0 && value.textValue().isBlank()))) invalid();
        if (value.isIntegralNumber() && (value.intValue() < schema.path("minimum").asInt(Integer.MIN_VALUE)
                || value.intValue() > schema.path("maximum").asInt(Integer.MAX_VALUE))) invalid();
    }
    private static void invalid() { throw new IllegalArgumentException("Invalid verification response"); }
}
