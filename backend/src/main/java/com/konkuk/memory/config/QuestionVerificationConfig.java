package com.konkuk.memory.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.service.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(QuestionVerificationProperties.class)
public class QuestionVerificationConfig {
    @Bean QuestionVerificationResources questionVerificationResources(ObjectMapper mapper) { return new QuestionVerificationResources(mapper); }
    @Bean QuestionVerificationResponseValidator questionVerificationResponseValidator(ObjectMapper mapper, QuestionVerificationResources resources) {
        return new QuestionVerificationResponseValidator(mapper, resources);
    }
    @Bean QuestionVerificationClient questionVerificationClient(QuestionVerificationProperties properties, QuestionVerificationResources resources,
            QuestionVerificationResponseValidator validator, ObjectMapper mapper) {
        return new OpenAiQuestionVerificationClient(properties, resources, validator, mapper);
    }
    @Bean QuestionVerificationDecisionPolicy questionVerificationDecisionPolicy(QuestionVerificationResources resources, QuestionVerificationResponseValidator validator) {
        return new QuestionVerificationDecisionPolicy(resources, validator);
    }
}
