package com.konkuk.memory.service;

import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.dto.verification.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.http.MediaType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.assertj.core.api.Assertions.*;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;

class VerificationSendAuthorizationTest {
    @Test void authorizationIsCheckedAtSendAndConsumedOnce() {
        var resources=new QuestionVerificationResources(MAPPER);var validator=new QuestionVerificationResponseValidator(MAPPER,resources);
        var builder=RestClient.builder();var server=MockRestServiceServer.bindTo(builder).build();
        var client=new OpenAiQuestionVerificationClient(new QuestionVerificationProperties(true,"mock","mock-model"),resources,validator,MAPPER,builder);
        ReflectionTestUtils.setField(client,"requireAuthorization",true);
        var req=request(VerificationQuestionType.PHOTO_DIRECT,VerificationEvidenceType.IMAGE);
        assertThat(VerificationSendAuthorization.with(req,()->false,()->client.verify(req)).errorCode()).isEqualTo("AUTHORIZATION_REQUIRED");
        server.expect(requestTo("https://api.openai.com/v1/responses")).andRespond(withSuccess(envelope(assessment(req).toString()).toString(),MediaType.APPLICATION_JSON));
        assertThat(VerificationSendAuthorization.with(req,()->true,()->client.verify(req)).errorCode()).isNull();
        assertThat(client.verify(req).errorCode()).isEqualTo("AUTHORIZATION_REQUIRED");server.verify();
    }
    @Test void permitCannotAuthorizeAnotherRequest() {
        var req=request(VerificationQuestionType.PHOTO_DIRECT,VerificationEvidenceType.IMAGE);
        var other=request(VerificationQuestionType.PHOTO_DIRECT,VerificationEvidenceType.IMAGE);
        assertThat(VerificationSendAuthorization.with(req,()->true,()->VerificationSendAuthorization.consume(other))).isFalse();
        assertThat(VerificationSendAuthorization.consume(req)).isFalse();
    }
}
