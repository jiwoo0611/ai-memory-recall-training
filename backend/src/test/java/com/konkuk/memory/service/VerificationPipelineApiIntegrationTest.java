package com.konkuk.memory.service;

import com.konkuk.memory.controller.VerifiedQuestionGenerationController;
import com.konkuk.memory.entity.*;
import com.konkuk.memory.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.Executor;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=VerificationPipelineApiIntegrationTest.TestApp.class)
@AutoConfigureMockMvc @ActiveProfiles("test")
class VerificationPipelineApiIntegrationTest {
    static final String DB="jdbc:h2:mem:qv_api_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url",()->DB);p.add("spring.datasource.username",()->"sa");p.add("spring.datasource.password",()->"");p.add("spring.datasource.driver-class-name",()->"org.h2.Driver");
        p.add("spring.flyway.url",()->DB);p.add("spring.flyway.user",()->"sa");p.add("spring.flyway.password",()->"");p.add("spring.flyway.clean-disabled",()->"true");p.add("spring.jpa.hibernate.ddl-auto",()->"validate");
    }
    @Configuration @Import({VerificationPipelineIntegrationTest.TestApp.class,VerifiedQuestionGenerationController.class})
    static class TestApp {
        @Bean VerifiedQuestionGenerationService generation(){return mock(VerifiedQuestionGenerationService.class);}
        @Bean("verificationWorker") Executor worker(){return Runnable::run;}
    }
    @Autowired MockMvc mvc;@Autowired VerificationPipelineStore store;@Autowired VerifiedQuestionGenerationService generation;
    @Autowired UserRepository users;@Autowired AlbumRepository albums;@Autowired PlatformTransactionManager tx;
    long user,other,album;String job;
    @BeforeEach void setup() {
        reset(generation);
        new TransactionTemplate(tx).executeWithoutResult(t->{
            var u=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","fixture","owner"));user=u.getId();
            other=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","fixture","other")).getId();
            album=albums.saveAndFlush(new Album(u,"fixture")).getId();
        });
        var run=store.create(user,album,UUID.randomUUID().toString());job=run.jobId();
        when(generation.create(eq(user),eq(album),anyString())).thenReturn(run);when(generation.enabled()).thenReturn(true);
    }
    String base(){return "/api/albums/"+album;}
    @Test void authenticatedStartReturnsJobWithoutAnswers() throws Exception {
        mvc.perform(post(base()+"/question-generation-jobs").with(jwt().jwt(j->j.subject(Long.toString(user))))
                .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\""+UUID.randomUUID()+"\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(job))
                .andExpect(jsonPath("$.generatorAnswerIndex").doesNotExist()).andExpect(jsonPath("$.reason").doesNotExist());
        verify(generation).process(user,album,job);
    }
    @Test void ownerCanPollButOtherUserCannot() throws Exception {
        mvc.perform(get(base()+"/question-generation-jobs/"+job).with(jwt().jwt(j->j.subject(Long.toString(user)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("QUEUED")).andExpect(jsonPath("$.missing.HARD").value(1));
        mvc.perform(get(base()+"/question-generation-jobs/"+job).with(jwt().jwt(j->j.subject(Long.toString(other)))))
                .andExpect(status().isNotFound());
    }
    @Test void unauthenticatedAndMalformedStartAreRejected() throws Exception {
        mvc.perform(post(base()+"/question-generation-jobs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(base()+"/question-generation-jobs").with(jwt().jwt(j->j.subject(Long.toString(user)))).contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":null}"))
                .andExpect(status().isBadRequest());verify(generation,never()).create(anyLong(),anyLong(),anyString());
    }
}
