package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class QuestionVerificationResources {
    private final String prompt;
    private final JsonNode schema;
    private final String version;
    private final int threshold;
    public QuestionVerificationResources(ObjectMapper mapper) {
        try {
            prompt = read("prompt-v1.txt");
            schema = mapper.readTree(read("schema-v1.json"));
            JsonNode rubric = mapper.readTree(read("rubric-v1.json"));
            version = rubric.required("version").asText();
            threshold = rubric.required("minimumRelevance").asInt();
            if (version.isBlank() || threshold != 4) throw new IllegalArgumentException("Invalid verification rubric");
        } catch (IOException e) { throw new IllegalStateException("Missing verification resources", e); }
    }
    private String read(String name) throws IOException {
        try (var in = new ClassPathResource("ai/question-verification/" + name).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    public String prompt() { return prompt; }
    public JsonNode schema() { return schema.deepCopy(); }
    public String version() { return version; }
    public int threshold() { return threshold; }
}
