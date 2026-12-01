package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.config.*;
import com.konkuk.memory.dto.verification.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.*;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;

class QuestionVerificationConfigurationTest {
    @Test void defaultsToDisabledWithoutAnyDatabaseOrCredentials() {
        new ApplicationContextRunner().withUserConfiguration(QuestionVerificationConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(QuestionVerificationProperties.class).enabled()).isFalse();
                    assertThat(context.getBean(QuestionVerificationClient.class).verify(null).errorCode()).isEqualTo("DISABLED");
                });
    }
    @Test void propertiesBindWithExplicitOptInAndRedactKey() {
        new ApplicationContextRunner().withUserConfiguration(QuestionVerificationConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues("app.ai.question-verification.enabled=true", "app.ai.question-verification.api-key=mock-secret",
                        "app.ai.question-verification.model=mock-vision").run(context -> {
                    var p = context.getBean(QuestionVerificationProperties.class);
                    assertThat(p.enabled()).isTrue(); assertThat(p.model()).isEqualTo("mock-vision");
                    assertThat(p.toString()).doesNotContain("mock-secret");
                });
    }
    @Test void imageBytesAreDefensivelyCopiedAndRedacted() {
        var image = request(VerificationQuestionType.PHOTO_DIRECT, VerificationEvidenceType.IMAGE).evidence().get(0).image();
        var copy = image.bytes(); copy[0] = 0;
        assertThat(image.bytes()[0]).isEqualTo((byte) 137);
        assertThat(image.toString()).isEqualTo("PreparedImage[REDACTED]");
    }
    @Test void arbitraryUrlOrImageFormatCannotBeSubmitted() {
        assertThatThrownBy(() -> new QuestionVerificationRequest.PreparedImage("image/png", new byte[]{1, 2, 3})).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void duplicateOptionsAreRejected() {
        assertThatThrownBy(() -> new QuestionVerificationRequest("c", VerificationQuestionType.METADATA, "q",
                java.util.List.of("a", "a", "b", "c"), java.util.List.of())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void generatedAnalysisIsNotAnAcceptedSource() {
        assertThatThrownBy(() -> QuestionVerificationRequest.Source.valueOf("GEMINI_ANALYSIS")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void metadataCannotClaimOriginalImageProvenance() {
        assertThatThrownBy(() -> new QuestionVerificationRequest.Evidence("e", VerificationEvidenceType.METADATA,
                QuestionVerificationRequest.Source.ORIGINAL_PHOTO, "r", "value", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
