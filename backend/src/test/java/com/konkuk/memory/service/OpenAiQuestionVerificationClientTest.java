package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.node.*;
import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;
import static com.konkuk.memory.dto.verification.VerificationEvidenceType.IMAGE;
import static com.konkuk.memory.dto.verification.VerificationQuestionType.PHOTO_DIRECT;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class OpenAiQuestionVerificationClientTest {
    final QuestionVerificationResources resources = new QuestionVerificationResources(MAPPER);
    final QuestionVerificationResponseValidator validator = new QuestionVerificationResponseValidator(MAPPER, resources);
    final QuestionVerificationRequest request = request(PHOTO_DIRECT, IMAGE);
    MockRestServiceServer server;
    OpenAiQuestionVerificationClient client;
    @BeforeEach void setup() { configure(true, "mock-verification-key", "mock-vision"); }
    void configure(boolean enabled, String key, String model) {
        var builder = RestClient.builder(); server = MockRestServiceServer.bindTo(builder).build();
        client = new OpenAiQuestionVerificationClient(new QuestionVerificationProperties(enabled, key, model), resources, validator, MAPPER, builder);
    }
    @AfterEach void verifyMocks() { server.verify(); }
    void respond(String response) {
        server.expect(requestTo("https://api.openai.com/v1/responses")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }
    @Test void sendsStructuredMultimodalRequestWithoutGeneratorAnswer() {
        server.expect(requestTo("https://api.openai.com/v1/responses"))
                .andExpect(header("Authorization", "Bearer mock-verification-key"))
                .andExpect(req -> {
                    var mock = (org.springframework.mock.http.client.MockClientHttpRequest) req;
                    String body = mock.getBodyAsString(StandardCharsets.UTF_8); var json = MAPPER.readTree(body);
                    assertThat(json.path("model").asText()).isEqualTo("mock-vision");
                    assertThat(json.path("store").booleanValue()).isFalse();
                    assertThat(json.at("/text/format/strict").booleanValue()).isTrue();
                    assertThat(json.at("/text/format/type").asText()).isEqualTo("json_schema");
                    assertThat(json.at("/input/0/content/2/image_url").asText()).startsWith("data:image/png;base64,");
                    assertThat(body).contains("ORIGINAL_PHOTO", "sourceReference", "candidate-1");
                    assertThat(body).doesNotContain("correctOptionIndex", "answer_key", "qualityScore", "proposedCorrect", "expectedAnswer");
                }).andRespond(withSuccess(envelope(assessment(request).toString()).toString(), MediaType.APPLICATION_JSON));
        var result = client.verify(request);
        assertThat(result.errorCode()).isNull();
        assertThat(result.responseModel()).isEqualTo("mock-vision-snapshot");
        assertThat(new QuestionVerificationDecisionPolicy(resources, validator).decide(request, 0, result).status()).isEqualTo(QuestionVerificationStatus.PASS);
    }
    @Test void disabledNeverCallsApi() { configure(false, "", ""); assertThat(client.verify(request).errorCode()).isEqualTo("DISABLED"); }
    @Test void missingKeyNeverCallsApi() { configure(true, "", "mock"); assertThat(client.verify(request).errorCode()).isEqualTo("NOT_CONFIGURED"); }
    @Test void missingModelNeverCallsApi() { configure(true, "mock", ""); assertThat(client.verify(request).errorCode()).isEqualTo("NOT_CONFIGURED"); }
    @Test void badModelNeverCallsApi() { configure(true, "mock", "bad model"); assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_MODEL_CONFIG"); }
    @Test void nullInputNeverCallsApi() { assertThat(client.verify(null).errorCode()).isEqualTo("INVALID_INPUT"); }
    @ParameterizedTest @ValueSource(ints = {401, 429, 500}) void apiErrorsAreUnverified(int status) {
        server.expect(requestTo("https://api.openai.com/v1/responses")).andRespond(withStatus(HttpStatusCode.valueOf(status)).body("sensitive provider details"));
        var result = client.verify(request);
        assertThat(result.errorCode()).isEqualTo("API_HTTP_" + status);
        assertThat(result.toString()).doesNotContain("sensitive provider details");
        assertThat(new QuestionVerificationDecisionPolicy(resources, validator).decide(request, 0, result).status()).isEqualTo(QuestionVerificationStatus.UNVERIFIED);
    }
    @Test void transportFailureIsUnverified() {
        server.expect(requestTo("https://api.openai.com/v1/responses")).andRespond(withException(new IOException("mock timeout")));
        assertThat(client.verify(request).errorCode()).isEqualTo("API_ERROR");
    }
    @Test void malformedJsonIsUnverified() { respond("{broken"); assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE"); }
    @Test void malformedAssessmentIsUnverified() { respond(envelope("not-json").toString()); assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE"); }
    @Test void incompleteIsUnverified() { respond(envelope("{}").put("status", "incomplete").toString()); assertThat(client.verify(request).errorCode()).isEqualTo("RESPONSE_NOT_COMPLETED"); }
    @Test void refusalIsUnverified() {
        var e = envelope("{}"); var part = (ObjectNode) e.at("/output/0/content/0"); part.remove("text"); part.put("type", "refusal").put("refusal", "mock refusal");
        respond(e.toString()); assertThat(client.verify(request).errorCode()).isEqualTo("MODEL_REFUSAL");
    }
    @Test void missingOutputIsUnverified() { var e = envelope("{}"); e.putArray("output"); respond(e.toString()); assertThat(client.verify(request).errorCode()).isEqualTo("MISSING_OUTPUT"); }
    @Test void missingAuditModelIsUnverified() { var e = envelope(assessment(request).toString()); e.remove("model"); respond(e.toString()); assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE"); }
    @Test void numericAuditModelIsUnverified() { var e = envelope(assessment(request).toString()).put("model", 7); respond(e.toString()); assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE"); }
    @Test void oversizedResponseIsUnverified() { respond(" ".repeat(131073)); assertThat(client.verify(request).errorCode()).isEqualTo("RESPONSE_TOO_LARGE"); }
    static Stream<Arguments> invalidResponses() {
        return Stream.of(
                Arguments.of("missing", (Consumer<ObjectNode>) a -> a.remove("contradiction")),
                Arguments.of("unknown property", (Consumer<ObjectNode>) a -> a.put("pass", true)),
                Arguments.of("coerced score", (Consumer<ObjectNode>) a -> a.put("relevanceScore", "5")),
                Arguments.of("float score", (Consumer<ObjectNode>) a -> a.put("relevanceScore", 4.5)),
                Arguments.of("score range", (Consumer<ObjectNode>) a -> a.put("relevanceScore", 6)),
                Arguments.of("wrong category", (Consumer<ObjectNode>) a -> a.put("questionType", "METADATA")),
                Arguments.of("wrong candidate", (Consumer<ObjectNode>) a -> a.put("candidateId", "other")),
                Arguments.of("null field", (Consumer<ObjectNode>) a -> a.putNull("premiseValid")),
                Arguments.of("invalid reference", (Consumer<ObjectNode>) a -> ((ObjectNode) a.at("/evidenceReferences/0")).put("evidenceId", "nonexistent")),
                Arguments.of("wrong evidence type", (Consumer<ObjectNode>) a -> ((ObjectNode) a.at("/evidenceReferences/0")).put("evidenceType", "METADATA")),
                Arguments.of("image quotation", (Consumer<ObjectNode>) a -> ((ObjectNode) a.at("/evidenceReferences/0")).put("quote", "fabricated")),
                Arguments.of("wrong scope", (Consumer<ObjectNode>) a -> ((ObjectNode) a.at("/evidenceReferences/0")).put("optionIndex", 0)),
                Arguments.of("duplicate option", (Consumer<ObjectNode>) a -> ((ObjectNode) a.at("/optionAssessments/1")).put("index", 0)),
                Arguments.of("inconsistent uniqueness", (Consumer<ObjectNode>) a -> a.put("answerUnique", false)),
                Arguments.of("inconsistent supported set", (Consumer<ObjectNode>) a -> a.putArray("supportedOptionIndices").add(1)),
                Arguments.of("duplicate supported index", (Consumer<ObjectNode>) a -> ((ArrayNode) a.get("supportedOptionIndices")).add(0)),
                Arguments.of("index range", (Consumer<ObjectNode>) a -> ((ObjectNode) a.at("/optionAssessments/0")).put("index", 4)),
                Arguments.of("blank reason", (Consumer<ObjectNode>) a -> a.put("reason", " ")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("invalidResponses")
    void invalidAssessmentIsUnverified(String name, Consumer<ObjectNode> mutation) {
        var a = assessment(request); mutation.accept(a); respond(envelope(a.toString()).toString());
        assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE");
    }
    @Test void duplicateJsonFieldsAreUnverified() {
        respond(envelope(assessment(request).toString().replace("\"relevanceScore\":5", "\"relevanceScore\":5,\"relevanceScore\":4")).toString());
        assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE");
    }
    @Test void trailingJsonIsUnverified() { respond(envelope(assessment(request) + " {}").toString()); assertThat(client.verify(request).errorCode()).isEqualTo("INVALID_RESPONSE"); }
    @Test void fabricatedMetadataQuoteIsUnverified() {
        var req = request(VerificationQuestionType.METADATA, VerificationEvidenceType.METADATA); var a = assessment(req);
        ((ObjectNode) a.at("/evidenceReferences/0")).put("quote", "invented"); respond(envelope(a.toString()).toString());
        assertThat(client.verify(req).errorCode()).isEqualTo("INVALID_RESPONSE");
    }
}
