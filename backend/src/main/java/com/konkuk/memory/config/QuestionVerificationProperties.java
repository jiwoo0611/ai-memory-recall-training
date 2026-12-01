package com.konkuk.memory.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.ai.question-verification")
public record QuestionVerificationProperties(boolean enabled, String apiKey, String model) {
    public QuestionVerificationProperties {
        apiKey = apiKey == null ? "" : apiKey.strip();
        model = model == null ? "" : model.strip();
    }
    @Override public String toString() { return "QuestionVerificationProperties[REDACTED]"; }
}
