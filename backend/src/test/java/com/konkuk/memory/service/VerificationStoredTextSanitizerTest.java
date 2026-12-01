package com.konkuk.memory.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class VerificationStoredTextSanitizerTest {
    @ParameterizedTest @ValueSource(strings = {
            "Bearer mock-private-token", "sk-abcdefghijklmnopqrstuv", "api_key=mock-private-value",
            "data:image/png;base64,AAAA", "eyJmockheader.mockpayload.mocksignature", "password=mock-private"})
    void removesSensitivePatterns(String input) {
        assertThat(VerificationStoredTextSanitizer.unsafe(input)).isTrue();
        assertThat(VerificationStoredTextSanitizer.clean(input, 1000)).isEqualTo("[REDACTED]");
    }
    @Test void boundsNecessaryReasonTextWithoutChangingNormalKorean() {
        assertThat(VerificationStoredTextSanitizer.clean("사진 근거 부족", 100)).isEqualTo("사진 근거 부족");
        assertThat(VerificationStoredTextSanitizer.clean("a".repeat(150), 100)).hasSize(100);
    }
    @Test void refusesArbitraryErrorMessagesAsCodes() {
        assertThat(VerificationStoredTextSanitizer.code("API_HTTP_429")).isEqualTo("API_HTTP_429");
        assertThat(VerificationStoredTextSanitizer.code("Bearer mock-token")).isEqualTo("INVALID_ERROR_CODE");
    }
}
