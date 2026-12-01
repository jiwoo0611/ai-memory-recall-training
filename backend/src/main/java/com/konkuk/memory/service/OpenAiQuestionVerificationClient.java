package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.*;
import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import java.net.http.HttpClient;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** No generator integration, persistence, retries, remote image fetches or startup API calls. */
public final class OpenAiQuestionVerificationClient implements QuestionVerificationClient {
    private final QuestionVerificationProperties properties;
    private final QuestionVerificationResources resources;
    private final QuestionVerificationResponseValidator validator;
    private final ObjectMapper mapper;
    private final RestClient client;
    private boolean requireAuthorization;
    public OpenAiQuestionVerificationClient(QuestionVerificationProperties properties, QuestionVerificationResources resources,
            QuestionVerificationResponseValidator validator, ObjectMapper mapper) {
        this(properties, resources, validator, mapper, productionBuilder());
        this.requireAuthorization = true;
    }
    OpenAiQuestionVerificationClient(QuestionVerificationProperties properties, QuestionVerificationResources resources,
            QuestionVerificationResponseValidator validator, ObjectMapper mapper, RestClient.Builder builder) {
        this.properties = properties; this.resources = resources; this.validator = validator; this.mapper = mapper;
        this.client = builder.baseUrl("https://api.openai.com").build();
    }
    private static RestClient.Builder productionBuilder() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder().requestFactory(factory);
    }
    @Override public QuestionVerificationClientResult verify(QuestionVerificationRequest request) {
        if (!properties.enabled()) return unavailable("DISABLED");
        if (properties.apiKey().isBlank() || properties.model().isBlank()) return unavailable("NOT_CONFIGURED");
        if (!properties.model().matches("[A-Za-z0-9._:-]{1,160}")) return unavailable("INVALID_MODEL_CONFIG");
        if (request == null) return unavailable("INVALID_INPUT");
        try {
            var content = new ArrayList<Map<String, Object>>();
            var manifest = new ArrayList<Map<String, Object>>();
            for (var evidence : request.evidence()) {
                var entry = new LinkedHashMap<String, Object>();
                entry.put("id", evidence.id()); entry.put("type", evidence.type()); entry.put("source", evidence.source());
                entry.put("sourceReference", evidence.sourceReference());
                if (evidence.value() != null) entry.put("value", evidence.value());
                manifest.add(entry);
            }
            content.add(Map.of("type", "input_text", "text", mapper.writeValueAsString(Map.of(
                    "candidateId", request.candidateId(), "questionType", request.questionType(), "question", request.question(),
                    "options", request.options(), "evidence", manifest))));
            for (var evidence : request.evidence()) if (evidence.image() != null) {
                content.add(Map.of("type", "input_text", "text", "Image evidenceId: " + evidence.id()));
                content.add(Map.of("type", "input_image", "image_url", "data:" + evidence.image().contentType()
                        + ";base64," + Base64.getEncoder().encodeToString(evidence.image().bytes())));
            }
            var body = Map.of("model", properties.model(), "store", false, "max_output_tokens", 4096,
                    "instructions", resources.prompt(), "input", List.of(Map.of("role", "user", "content", content)),
                    "text", Map.of("format", Map.of("type", "json_schema", "name", "question_verification_v1",
                            "strict", true, "schema", resources.schema())));
            if (requireAuthorization && !VerificationSendAuthorization.consume(request)) return unavailable("AUTHORIZATION_REQUIRED");
            return client.post().uri("/v1/responses").contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + properties.apiKey()).body(body).exchange((req, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) return unavailable("API_HTTP_" + response.getStatusCode().value());
                        byte[] bytes = response.getBody().readNBytes(131073);
                        if (bytes.length > 131072) return unavailable("RESPONSE_TOO_LARGE");
                        return decode(new String(bytes, StandardCharsets.UTF_8), request);
                    });
        } catch (Exception e) { return unavailable("API_ERROR"); } // Never log provider bodies/credentials/images.
    }
    private QuestionVerificationClientResult decode(String json, QuestionVerificationRequest request) {
        try {
            var strict = mapper.copy().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            JsonNode envelope = strict.readTree(json);
            if (!"completed".equals(envelope.path("status").asText())) return unavailable("RESPONSE_NOT_COMPLETED");
            if (envelope.hasNonNull("error")) return unavailable("API_RESPONSE_ERROR");
            if (!envelope.path("model").isTextual() || !envelope.path("id").isTextual()) return unavailable("INVALID_RESPONSE");
            String model = envelope.path("model").asText("");
            String id = envelope.path("id").asText("");
            if (model.isBlank() || id.isBlank() || !envelope.path("output").isArray()) return unavailable("INVALID_RESPONSE");
            String text = null;
            for (JsonNode item : envelope.path("output")) {
                if ("reasoning".equals(item.path("type").asText())) continue; // Never retain chain of thought.
                if (!"message".equals(item.path("type").asText()) || !"assistant".equals(item.path("role").asText())
                        || !"completed".equals(item.path("status").asText()) || !item.path("content").isArray()) return unavailable("INVALID_RESPONSE");
                for (JsonNode part : item.path("content")) {
                    if ("refusal".equals(part.path("type").asText())) return unavailable("MODEL_REFUSAL");
                    if (!"output_text".equals(part.path("type").asText()) || !part.path("text").isTextual() || text != null) return unavailable("INVALID_RESPONSE");
                    text = part.get("text").textValue();
                }
            }
            if (text == null) return unavailable("MISSING_OUTPUT");
            return new QuestionVerificationClientResult(validator.parse(text, request), null, "OPENAI",
                    properties.model(), model, resources.version(), id);
        } catch (Exception e) { return unavailable("INVALID_RESPONSE"); }
    }
    private QuestionVerificationClientResult unavailable(String code) {
        return QuestionVerificationClientResult.unavailable(properties.model(), resources.version(), code);
    }
}
