package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.konkuk.memory.config.*;
import com.konkuk.memory.controller.QuestionVerificationController;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationHistoryDtos.*;
import com.konkuk.memory.entity.*;
import com.konkuk.memory.exception.*;
import com.konkuk.memory.repository.*;
import com.konkuk.memory.security.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import static com.konkuk.memory.service.QuestionVerificationTestFixtures.*;
import static com.konkuk.memory.dto.verification.VerificationQuestionType.PHOTO_DIRECT;
import static com.konkuk.memory.dto.verification.VerificationEvidenceType.IMAGE;
import static com.konkuk.memory.dto.verification.QuestionVerificationStatus.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Random in-memory H2 only, real V1..V15 Flyway + Hibernate validate, no external AI bean use. */
@SpringBootTest(classes = QuestionVerificationHistoryIntegrationTest.TestApp.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QuestionVerificationHistoryIntegrationTest {
    static final String DB_URL = "jdbc:h2:mem:qv_phase2_" + UUID.randomUUID()
            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000";
    @DynamicPropertySource static void isolatedDatabase(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> DB_URL); p.add("spring.datasource.username", () -> "sa");
        p.add("spring.datasource.password", () -> ""); p.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        p.add("spring.flyway.url", () -> DB_URL); p.add("spring.flyway.user", () -> "sa"); p.add("spring.flyway.password", () -> "");
        p.add("spring.flyway.enabled", () -> "true"); p.add("spring.flyway.clean-disabled", () -> "true");
        p.add("spring.jpa.hibernate.ddl-auto", () -> "validate"); p.add("spring.sql.init.mode", () -> "never");
        p.add("app.ai.question-verification.enabled", () -> "false");
        p.add("app.ai.question-verification.api-key", () -> ""); p.add("app.ai.question-verification.model", () -> "");
    }
    @Configuration @EnableAutoConfiguration
    @EntityScan("com.konkuk.memory.entity")
    @EnableJpaRepositories("com.konkuk.memory.repository")
    @Import({QuestionVerificationConfig.class, QuestionVerificationPersistenceService.class, QuestionVerificationQueryService.class,
            QuestionVerificationController.class, GlobalExceptionHandler.class, SecurityConfig.class,
            SecurityErrorHandler.class, RevokedTokenStore.class, RevokedTokenRepository.class, TokenService.class, TrainingSessionNumberListener.class})
    static class TestApp {}
    @Autowired QuestionVerificationPersistenceService writes;
    @Autowired QuestionVerificationQueryService reads;
    @Autowired QuestionVerificationResources resources;
    @Autowired QuestionVerificationResponseValidator validator;
    @Autowired QuestionVerificationJobRepository jobs;
    @Autowired QuestionVerificationCandidateRepository candidates;
    @Autowired QuestionVerificationAttemptRepository attempts;
    @Autowired UserRepository users;
    @Autowired AlbumRepository albums;
    @Autowired PhotoRepository photos;
    @Autowired TrainingSessionRepository sessions;
    @Autowired QuestionRepository questions;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired TokenService tokens;
    @Autowired ObjectMapper mapper;
    @Autowired PlatformTransactionManager transactions;
    Long owner, other, albumId, sessionId;
    String jobId;
    @BeforeEach void setup() {
        assertThat(db.getDataSource()).isNotNull();
        assertThat(DB_URL).startsWith("jdbc:h2:mem:qv_phase2_");
        new TransactionTemplate(transactions).executeWithoutResult(t -> {
            var user = users.saveAndFlush(new User(UUID.randomUUID() + "@example.test", "fixture", "owner")); owner = user.getId();
            other = users.saveAndFlush(new User(UUID.randomUUID() + "@example.test", "fixture", "other")).getId();
            var album = albums.saveAndFlush(new Album(user, "fixture")); albumId = album.getId();
            var photo = photos.saveAndFlush(new Photo(user, album, UUID.randomUUID().toString(), "fixture.png", "image/png", 1));
            var session = new TrainingSession(photo); session.markInProgress(); sessionId = sessions.saveAndFlush(session).getId();
        });
        jobId = "job-" + UUID.randomUUID(); writes.createJob(owner, jobId, albumId, sessionId);
    }
    QuestionVerificationRequest candidate() { return candidate(PHOTO_DIRECT, IMAGE); }
    QuestionVerificationRequest candidate(VerificationQuestionType type, VerificationEvidenceType evidenceType) {
        var base = request(type, evidenceType);
        var req = new QuestionVerificationRequest("candidate-" + UUID.randomUUID(), type, base.question(), base.options(), base.evidence());
        writes.registerCandidate(owner, jobId, req, 0, 81); return req;
    }
    QuestionVerificationClientResult evaluation(QuestionVerificationRequest req, int score) throws Exception {
        return evaluation(req, assessment(req).put("relevanceScore", score));
    }
    QuestionVerificationClientResult evaluation(QuestionVerificationRequest req, ObjectNode assessment) throws Exception {
        return new QuestionVerificationClientResult(validator.parse(assessment.toString(), req), null,
                "OPENAI", "mock-vision", "mock-vision-snapshot", resources.version(), "resp_mock");
    }
    QuestionVerificationClientResult unavailable() { return QuestionVerificationClientResult.unavailable("mock-vision", resources.version(), "API_HTTP_429"); }
    void complete() { new TransactionTemplate(transactions).executeWithoutResult(t -> sessions.findById(sessionId).orElseThrow().markCompleted()); }
    String path(String suffix) { return "/api/users/me/question-verification/" + suffix; }
    @Test void migratesV15AndValidatesAgainstAnIsolatedH2() {
        assertThat(db.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version='15' AND success=TRUE", Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM question_verification_jobs WHERE job_key=?", Integer.class, jobId)).isEqualTo(1);
    }
    @Test void retainsCandidateWithoutAnyFinalQuestionOrSession() {
        String unbound = "unbound-" + UUID.randomUUID(); writes.createJob(owner, unbound, albumId, null);
        var base = request(PHOTO_DIRECT, IMAGE);
        var req = new QuestionVerificationRequest("unbound-" + UUID.randomUUID(), PHOTO_DIRECT, base.question(), base.options(), base.evidence());
        writes.registerCandidate(owner, unbound, req, 0, 70); writes.appendEvaluation(owner, req.candidateId(), req, unavailable());
        assertThat(reads.history(owner, req.candidateId(), 0, 20).totalElements()).isEqualTo(1);
        assertThat(reads.get(owner, req.candidateId()).detailsAvailable()).isFalse();
        assertThat(questions.findAllByTrainingSession_IdAndTrainingSession_Photo_User_IdOrderByQuestionOrderAsc(sessionId, owner)).isEmpty();
    }
    @Test void appendsAttemptsInsteadOfOverwritingAndKeepsUnverifiedNull() throws Exception {
        var req = candidate();
        assertThat(writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5))).isEqualTo(1);
        assertThat(writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 2))).isEqualTo(2);
        assertThat(writes.appendEvaluation(owner, req.candidateId(), req, unavailable())).isEqualTo(3);
        complete(); var history = reads.history(owner, req.candidateId(), 0, 20);
        assertThat(history.totalElements()).isEqualTo(3);
        assertThat(history.items()).extracting(a -> a.detail().status()).containsExactly(UNVERIFIED, FAIL, PASS);
        assertThat(history.items().get(0).detail().relevanceScore()).isNull();
        assertThat(history.items().get(0).detail().validEvidence()).isNull();
        assertThat(history.items().get(0).detail().errorCode()).isEqualTo("API_HTTP_429");
        var detail = reads.get(owner, req.candidateId()).detail();
        assertThat(detail.generationQualityScore()).isEqualTo(81); assertThat(detail.latestEvaluation().detail().relevanceScore()).isNull();
        assertThat(detail.selected()).isFalse();
    }
    @Test void recomputesDecisionRatherThanAcceptingAClaimedPass() throws Exception {
        var req = candidate(); var valid = evaluation(req, 5);
        var invalid = new QuestionVerificationClientResult(valid.assessment(), null, "GEMINI", "mock", "mock", resources.version(), "id");
        writes.appendEvaluation(owner, req.candidateId(), req, invalid); complete();
        assertThat(reads.get(owner, req.candidateId()).detail().latestEvaluation().detail().status()).isEqualTo(UNVERIFIED);
    }
    @Test void wrongAnswerIsFailAndHasItsIndependentAnswerSaved() throws Exception {
        var base = request(PHOTO_DIRECT, IMAGE);
        var req = new QuestionVerificationRequest("mismatch-" + UUID.randomUUID(), PHOTO_DIRECT, base.question(), base.options(), base.evidence());
        writes.registerCandidate(owner, jobId, req, 1, 99); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5)); complete();
        var detail = reads.get(owner, req.candidateId()).detail();
        assertThat(detail.generatorAnswerIndex()).isEqualTo(1);
        assertThat(detail.latestEvaluation().detail().independentAnswerIndices()).containsExactly(0);
        assertThat(detail.latestEvaluation().detail().status()).isEqualTo(FAIL);
        assertThat(detail.latestEvaluation().detail().reasonCodes()).contains("ANSWER_MISMATCH");
    }
    @Test void alteredCandidateCannotAppendToExistingIdentity() {
        var req = candidate(); var changed = new QuestionVerificationRequest(req.candidateId(), req.questionType(), "changed", req.options(), req.evidence());
        assertThatThrownBy(() -> writes.appendEvaluation(owner, req.candidateId(), changed, unavailable())).isInstanceOf(ApiException.class);
        assertThat(reads.history(owner, req.candidateId(), 0, 20).totalElements()).isZero();
    }
    @Test void duplicateCandidateCannotOverwriteSnapshot() {
        var req = candidate();
        assertThatThrownBy(() -> writes.registerCandidate(owner, jobId, req, 2, 0)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        complete(); assertThat(reads.get(owner, req.candidateId()).detail().generatorAnswerIndex()).isZero();
    }
    @Test void evaluationSurvivesUnrelatedOuterTransactionRollback() {
        var req = candidate();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(t -> {
            writes.appendEvaluation(owner, req.candidateId(), req, unavailable()); throw new IllegalStateException("fixture rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(reads.history(owner, req.candidateId(), 0, 20).totalElements()).isEqualTo(1);
    }
    @Test void concurrentReverificationAssignsDistinctConsecutiveAttempts() throws Exception {
        var req = candidate(); var pool = Executors.newFixedThreadPool(4);
        try {
            var futures = pool.invokeAll(IntStream.range(0, 4).mapToObj(i -> (Callable<Integer>) () -> writes.appendEvaluation(owner, req.candidateId(), req, unavailable())).toList());
            List<Integer> numbers = new ArrayList<>(); for (var future : futures) numbers.add(future.get(20, TimeUnit.SECONDS));
            assertThat(numbers).containsExactlyInAnyOrder(1, 2, 3, 4);
            assertThat(reads.history(owner, req.candidateId(), 0, 20).totalElements()).isEqualTo(4);
        } finally { pool.shutdownNow(); }
    }
    @Test void lockedResponsesOmitAnswersEvidenceReasonsStatusAndQuestion() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5));
        for (var suffix : List.of("candidates/" + req.candidateId(), "candidates/" + req.candidateId() + "/attempts", "jobs/" + jobId + "/candidates")) {
            String json = mvc.perform(get(path(suffix)).with(jwt().jwt(j -> j.subject(owner.toString())))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(json).doesNotContain("generatorAnswerIndex", "independentAnswerIndices", "evidenceReferences", "reasonCodes", "relevanceScore", "PASS", "questionType", req.question());
            assertThat(json).contains("\"detailsAvailable\":false");
        }
        mvc.perform(get(path("jobs/" + jobId + "/statistics")).with(jwt().jwt(j -> j.subject(owner.toString()))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("VERIFICATION_DETAILS_LOCKED"));
    }
    @Test void completedOwnerCanReadAllDetailsAndPagedHistory() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5));
        writes.appendEvaluation(owner, req.candidateId(), req, unavailable()); complete();
        mvc.perform(get(path("candidates/" + req.candidateId())).with(jwt().jwt(j -> j.subject(owner.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.detail.generatorAnswerIndex").value(0))
                .andExpect(jsonPath("$.detail.latestEvaluation.detail.status").value("UNVERIFIED"));
        mvc.perform(get(path("candidates/" + req.candidateId() + "/attempts?page=1&size=1")).with(jwt().jwt(j -> j.subject(owner.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].attemptNumber").value(1)).andExpect(jsonPath("$.items[0].detail.status").value("PASS"));
    }
    @Test void unauthorizedAndCrossOwnerQueriesAreBlocked() throws Exception {
        var req = candidate(); complete();
        for (var suffix : List.of("candidates/" + req.candidateId(), "candidates/" + req.candidateId() + "/attempts", "jobs/" + jobId + "/candidates", "jobs/" + jobId + "/statistics")) {
            mvc.perform(get(path(suffix))).andExpect(status().isUnauthorized());
            mvc.perform(get(path(suffix)).with(jwt().jwt(j -> j.subject(other.toString())))).andExpect(status().isNotFound());
        }
        mvc.perform(get(path("candidates/" + req.candidateId())).header("Authorization", "Bearer invalid-fixture-token")).andExpect(status().isUnauthorized());
    }
    @Test void actualSignedBearerTokenUsesExistingSecurityChain() throws Exception {
        var req = candidate();
        String token = tokens.issue(owner).accessToken();
        mvc.perform(get(path("candidates/" + req.candidateId())).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.detailsAvailable").value(false));
    }
    @Test void crossOwnerWritesAndForeignAlbumBindingAreBlocked() {
        var req = candidate();
        assertThatThrownBy(() -> writes.appendEvaluation(other, req.candidateId(), req, unavailable())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> writes.createJob(other, "foreign-" + UUID.randomUUID(), albumId, sessionId)).isInstanceOf(ApiException.class);
    }
    @Test void paginationLimitsAreEnforced() throws Exception {
        var req = candidate();
        for (String query : List.of("page=-1", "size=0", "size=101"))
            mvc.perform(get(path("candidates/" + req.candidateId() + "/attempts?" + query)).with(jwt().jwt(j -> j.subject(owner.toString())))).andExpect(status().isBadRequest());
    }
    @Test void statisticsUseLatestCandidateOutcomeAndSeparateAttemptsAndPending() throws Exception {
        var a = candidate(); writes.appendEvaluation(owner, a.candidateId(), a, evaluation(a, 5)); writes.appendEvaluation(owner, a.candidateId(), a, evaluation(a, 2));
        var b = candidate(VerificationQuestionType.METADATA, VerificationEvidenceType.METADATA); writes.appendEvaluation(owner, b.candidateId(), b, evaluation(b, 4));
        var c = candidate(); writes.appendEvaluation(owner, c.candidateId(), c, unavailable());
        candidate();
        var e = candidate(VerificationQuestionType.RECALL_GUIDED, VerificationEvidenceType.USER_CONFIRMED); writes.appendEvaluation(owner, e.candidateId(), e, evaluation(e, 3));
        complete(); var stats = reads.statistics(owner, jobId);
        assertThat(stats.totalCandidates()).isEqualTo(5); assertThat(stats.totalAttempts()).isEqualTo(5);
        assertThat(stats.passCandidates()).isEqualTo(1); assertThat(stats.failCandidates()).isEqualTo(2);
        assertThat(stats.unverifiedCandidates()).isEqualTo(1); assertThat(stats.pendingCandidates()).isEqualTo(1);
        assertThat(stats.evaluatedCandidates()).isEqualTo(3);
        assertThat(stats.passRateAllCandidates()).isEqualTo(0.2);
        assertThat(stats.passRateEvaluatedCandidates()).isCloseTo(1.0 / 3, within(0.00001));
        assertThat(stats.averageRelevanceScore()).isEqualTo(3.0);
        assertThat(stats.failReasonCandidateCounts()).containsEntry("LOW_RELEVANCE", 2L);
        assertThat(stats.byQuestionType().get(PHOTO_DIRECT)).isEqualTo(new Counts(3, 1, 0, 1, 1));
        mvc.perform(get(path("jobs/" + jobId + "/statistics")).with(jwt().jwt(j -> j.subject(owner.toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCandidates").value(5));
    }
    @Test void zeroDenominatorsReturnNullRatherThanInventedZeroRate() {
        complete(); var stats = reads.statistics(owner, jobId);
        assertThat(stats.passRateAllCandidates()).isNull(); assertThat(stats.passRateEvaluatedCandidates()).isNull(); assertThat(stats.averageRelevanceScore()).isNull();
    }
    @Test void unverifiedDoesNotParticipateInEvaluatedDenominatorOrAverage() {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, unavailable()); complete();
        var stats = reads.statistics(owner, jobId); assertThat(stats.passRateAllCandidates()).isZero();
        assertThat(stats.passRateEvaluatedCandidates()).isNull(); assertThat(stats.averageRelevanceScore()).isNull();
    }
    Long finalQuestion(QuestionVerificationRequest req) {
        return new TransactionTemplate(transactions).execute(t -> questions.saveAndFlush(new Question(sessions.findById(sessionId).orElseThrow(),
                1, req.question(), Question.Type.PHOTO_CLUE, "{}", true, "fixture reference", "fixture", Question.Format.MULTIPLE_CHOICE,
                json(req.options()), "{\"correctOptionIndex\":0}")).getId());
    }
    String json(Object value) { try { return mapper.writeValueAsString(value); } catch (Exception e) { throw new AssertionError(e); } }
    @Test void selectedPassLinksOnlyMatchingFinalQuestionAndPreservesQuality() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5));
        Long id = finalQuestion(req); writes.markSelected(owner, req.candidateId(), id); complete();
        var detail = reads.get(owner, req.candidateId()).detail();
        assertThat(detail.selected()).isTrue(); assertThat(detail.selectedQuestionId()).isEqualTo(id);
        assertThat(detail.generationQualityScore()).isEqualTo(81); assertThat(detail.latestEvaluation().detail().relevanceScore()).isEqualTo(5);
    }
    @Test void failedCandidateCannotBeMarkedSelected() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 2));
        Long id = finalQuestion(req); assertThatThrownBy(() -> writes.markSelected(owner, req.candidateId(), id)).isInstanceOf(ApiException.class);
    }
    @Test void selectionParticipatesInPublicationTransactionAndRollsBackAtomically() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(t -> {
            var question = questions.saveAndFlush(new Question(sessions.findById(sessionId).orElseThrow(), 1,
                    req.question(), Question.Type.PHOTO_CLUE, "{}", true, "fixture", "fixture", Question.Format.MULTIPLE_CHOICE,
                    json(req.options()), "{\"correctOptionIndex\":0}"));
            writes.markSelected(owner, req.candidateId(), question.getId());
            throw new IllegalStateException("fixture publication rollback");
        })).isInstanceOf(IllegalStateException.class);
        complete(); assertThat(reads.get(owner, req.candidateId()).detail().selected()).isFalse();
        assertThat(reads.history(owner, req.candidateId(), 0, 20).totalElements()).isEqualTo(1);
    }
    @Test void mismatchingFinalQuestionCannotBeLinkedToPassedCandidate() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5));
        var changed = new QuestionVerificationRequest(req.candidateId(), req.questionType(), "Different question", req.options(), req.evidence());
        Long id = finalQuestion(changed);
        assertThatThrownBy(() -> writes.markSelected(owner, req.candidateId(), id)).isInstanceOf(ApiException.class);
    }
    @Test void invalidEvidenceReferenceBecomesUnverifiedWithoutStoringUntrustedAssessment() throws Exception {
        var req = candidate(); var tree = assessment(req);
        ((ObjectNode) tree.at("/evidenceReferences/0")).put("evidenceId", "foreign-photo");
        var result = new QuestionVerificationClientResult(mapper.treeToValue(tree, QuestionVerificationAssessment.class), null,
                "OPENAI", "mock", "mock", resources.version(), "fixture");
        writes.appendEvaluation(owner, req.candidateId(), req, result); complete();
        var detail = reads.get(owner, req.candidateId()).detail().latestEvaluation().detail();
        assertThat(detail.status()).isEqualTo(UNVERIFIED); assertThat(detail.relevanceScore()).isNull();
        assertThat(detail.evidenceReferences()).isEmpty(); assertThat(detail.reason()).isNull();
    }
    @Test void jobCanBindSessionOnlyOnceAndUnboundDataStaysLocked() {
        String unbound = "unbound-" + UUID.randomUUID(); writes.createJob(owner, unbound, albumId, null);
        complete(); assertThatThrownBy(() -> reads.statistics(owner, unbound)).isInstanceOf(ApiException.class);
        writes.bindSession(owner, unbound, sessionId); assertThat(reads.statistics(owner, unbound).totalCandidates()).isZero();
        assertThatThrownBy(() -> writes.bindSession(owner, unbound, sessionId)).isInstanceOf(ApiException.class);
    }
    @Test void deletingFinalSessionDoesNotDeleteCandidateOrAttemptAndRelocksDetails() throws Exception {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, 5)); complete();
        db.update("DELETE FROM training_sessions WHERE id=?", sessionId);
        assertThat(reads.get(owner, req.candidateId()).detailsAvailable()).isFalse();
        assertThat(reads.history(owner, req.candidateId(), 0, 20).totalElements()).isEqualTo(1);
        assertThatThrownBy(() -> writes.bindSession(owner, jobId, sessionId)).isInstanceOf(ApiException.class);
    }
    @Test void storesOnlyMinimizedSanitizedAssessmentNotImagesQuotesOrRawResponse() throws Exception {
        var req = candidate(); var a = assessment(req).put("reason", "Bearer mock-private-token");
        writes.appendEvaluation(owner, req.candidateId(), req, evaluation(req, a)); complete();
        var detail = reads.get(owner, req.candidateId()).detail().latestEvaluation().detail();
        assertThat(detail.reason()).isEqualTo("[REDACTED]");
        var row = db.queryForMap("SELECT * FROM question_verification_attempts WHERE candidate_id=(SELECT id FROM question_verification_candidates WHERE candidate_key=?)", req.candidateId());
        assertThat(row.toString()).doesNotContain("mock-private-token", "base64", "iVBOR", "resp_mock", "quote", "observation", "bytes");
        assertThat(detail.evidenceReferences()).hasSize(5);
    }
    @Test void databaseRejectsUnverifiedWithNumericScore() {
        var req = candidate(); writes.appendEvaluation(owner, req.candidateId(), req, unavailable());
        assertThatThrownBy(() -> db.update("UPDATE question_verification_attempts SET relevance_score=1 WHERE candidate_id=(SELECT id FROM question_verification_candidates WHERE candidate_key=?)", req.candidateId()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
