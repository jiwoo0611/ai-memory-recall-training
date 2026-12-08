package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.service.GeminiRecallGradingClient.FactGrade;
import com.konkuk.memory.service.GeminiRecallGradingClient.ReferenceFact;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiRecallGradingClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GeminiRecallGradingClient client =
            new GeminiRecallGradingClient(
                    "test-key",
                    "gemini-3.5-flash-lite",
                    objectMapper
            );

    private final List<ReferenceFact> facts = List.of(
            new ReferenceFact(101L, "부산에 갔다"),
            new ReferenceFact(102L, "친구와 케이크를 먹었다")
    );

    @Test
    void normalizesValidGradesAndTrimsTextFields() throws Exception {
        List<FactGrade> grades = client.normalize(
                """
                {
                  "grades": [
                    {
                      "factId": 101,
                      "recalled": true,
                      "evidenceQuote": " 부산에 갔다 ",
                      "note": " 장소가 일치함 "
                    },
                    {
                      "factId": 102,
                      "recalled": false,
                      "evidenceQuote": "",
                      "note": "케이크 정보가 누락됨"
                    }
                  ]
                }
                """,
                facts,
                "부산에 갔다"
        );

        assertThat(grades).hasSize(2);
        assertThat(grades.get(0).factId()).isEqualTo(101L);
        assertThat(grades.get(0).recalled()).isTrue();
        assertThat(grades.get(0).evidenceQuote()).isEqualTo("부산에 갔다");
        assertThat(grades.get(0).note()).isEqualTo("장소가 일치함");
        assertThat(grades.get(1).recalled()).isFalse();
    }

    @Test
    void rejectsInvalidJson() {
        assertThatThrownBy(() ->
                client.normalize("not-json", facts, "부산에 갔다")
        ).isInstanceOf(Exception.class);
    }

    @Test
    void rejectsDuplicateFactIds() {
        assertInvalid(
                """
                {
                  "grades": [
                    {"factId": 101, "recalled": true, "evidenceQuote": "부산에 갔다", "note": "일치"},
                    {"factId": 101, "recalled": false, "evidenceQuote": "", "note": "누락"}
                  ]
                }
                """,
                "부산에 갔다"
        );
    }

    @Test
    void rejectsMissingFactIds() {
        assertInvalid(
                """
                {
                  "grades": [
                    {"factId": 101, "recalled": true, "evidenceQuote": "부산에 갔다", "note": "일치"},
                    {"factId": 999, "recalled": false, "evidenceQuote": "", "note": "알 수 없음"}
                  ]
                }
                """,
                "부산에 갔다"
        );
    }

    @Test
    void rejectsEvidenceQuoteNotFoundInResponse() {
        assertInvalid(
                """
                {
                  "grades": [
                    {"factId": 101, "recalled": true, "evidenceQuote": "서울에 갔다", "note": "장소가 다름"},
                    {"factId": 102, "recalled": false, "evidenceQuote": "", "note": "누락"}
                  ]
                }
                """,
                "부산에 갔다"
        );
    }

    @Test
    void rejectsRecalledGradeWithoutEvidence() {
        assertInvalid(
                """
                {
                  "grades": [
                    {"factId": 101, "recalled": true, "evidenceQuote": "", "note": "근거 없음"},
                    {"factId": 102, "recalled": false, "evidenceQuote": "", "note": "누락"}
                  ]
                }
                """,
                "부산에 갔다"
        );
    }

    @Test
    void rejectsBlankGradeNote() {
        assertInvalid(
                """
                {
                  "grades": [
                    {"factId": 101, "recalled": true, "evidenceQuote": "부산에 갔다", "note": "   "},
                    {"factId": 102, "recalled": false, "evidenceQuote": "", "note": "누락"}
                  ]
                }
                """,
                "부산에 갔다"
        );
    }

    @Test
    void rejectsMissingApiKeyBeforeCallingGemini() {
        GeminiRecallGradingClient noKeyClient =
                new GeminiRecallGradingClient(
                        "",
                        "gemini-3.5-flash-lite",
                        objectMapper
                );

        assertThatThrownBy(() ->
                noKeyClient.grade(facts, "부산에 갔다")
        ).isInstanceOf(ApiException.class);
    }

    private void assertInvalid(String output, String responseText) {
        assertThatThrownBy(() ->
                client.normalize(output, facts, responseText)
        ).isInstanceOf(ApiException.class);
    }
}
