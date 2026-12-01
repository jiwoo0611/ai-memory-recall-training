package com.konkuk.memory.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationHistoryDtos.*;
import com.konkuk.memory.entity.*;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import static com.konkuk.memory.service.VerificationStoredTextSanitizer.*;

/** Trusted server-internal write boundary. Deliberately no public write API or AI client dependency. */
@Service
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class QuestionVerificationPersistenceService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate contextDb;
    private final QuestionVerificationJobRepository jobs;
    private final QuestionVerificationCandidateRepository candidates;
    private final QuestionVerificationAttemptRepository attempts;
    private final AlbumRepository albums;
    private final TrainingSessionRepository sessions;
    private final QuestionRepository questions;
    private final QuestionVerificationDecisionPolicy policy;
    private final QuestionVerificationResources resources;
    private final ObjectMapper mapper;
    public QuestionVerificationPersistenceService(QuestionVerificationJobRepository jobs,
            QuestionVerificationCandidateRepository candidates, QuestionVerificationAttemptRepository attempts,
            AlbumRepository albums, TrainingSessionRepository sessions, QuestionRepository questions,
            QuestionVerificationDecisionPolicy policy, QuestionVerificationResources resources, ObjectMapper mapper) {
        this.jobs = jobs; this.candidates = candidates; this.attempts = attempts; this.albums = albums;
        this.sessions = sessions; this.questions = questions; this.policy = policy; this.resources = resources; this.mapper = mapper;
    }
    @Transactional
    public String createJob(Long userId, String generationJobId, Long albumId, Long sessionId) {
        key(generationJobId);
        Album album = albums.findByIdAndUser_Id(albumId, userId).orElseThrow(QuestionVerificationPersistenceService::notFound);
        TrainingSession session = sessionId == null ? null : ownedSession(userId, sessionId, albumId);
        return jobs.saveAndFlush(new QuestionVerificationJob(generationJobId, album, session)).getJobKey();
    }
    /** One-time association. A job can exist and retain rejected candidates before any training exists. */
    @Transactional
    public void bindSession(Long userId, String jobId, Long sessionId) {
        var job = jobs.lockOwned(jobId, userId).orElseThrow(QuestionVerificationPersistenceService::notFound);
        if (job.hasBoundSession()) throw conflict();
        job.bindSession(ownedSession(userId, sessionId, job.getAlbum().getId()));
    }
    public String registerCandidate(Long userId, String jobId, QuestionVerificationRequest request,
                                    int generatorAnswerIndex, Integer generationQualityScore) {
        if (request == null || generatorAnswerIndex < 0 || generatorAnswerIndex > 3) throw invalid();
        key(request.candidateId());
        if (unsafe(request.question()) || request.options().stream().anyMatch(VerificationStoredTextSanitizer::unsafe)) throw invalid();
        var job = jobs.findByJobKeyAndUser_Id(jobId, userId).orElseThrow(QuestionVerificationPersistenceService::notFound);
        return candidates.saveAndFlush(new QuestionVerificationCandidate(request.candidateId(), job, request.questionType(),
                request.question(), json(request.options()), generatorAnswerIndex, generationQualityScore)).getCandidateKey();
    }
    /** Called AFTER the AI call, outside the caller's transaction. Lock serializes attempt numbers. */
    public int appendEvaluation(Long userId, String candidateId, QuestionVerificationRequest request,
                                QuestionVerificationClientResult evaluation) {
        return append(userId, candidateId, request, evaluation, null);
    }
    public int appendPreparedEvaluation(Long userId, String candidateId, QuestionVerificationRequest request,
            QuestionVerificationClientResult evaluation, VerificationEvidenceDtos.PreparedEvidence prepared) {
        return append(userId, candidateId, request, evaluation, prepared);
    }
    private int append(Long userId, String candidateId, QuestionVerificationRequest request,
            QuestionVerificationClientResult evaluation, VerificationEvidenceDtos.PreparedEvidence prepared) {
        var candidate = candidates.lockOwned(candidateId, userId).orElseThrow(QuestionVerificationPersistenceService::notFound);
        if (request == null || !candidate.getCandidateKey().equals(request.candidateId())
                || candidate.getQuestionType() != request.questionType() || !candidate.getQuestionText().equals(request.question())
                || !candidate.getOptionsJson().equals(json(request.options()))) throw invalid();
        // Recompute with phase-1 policy and the immutable stored generator key; caller cannot submit PASS.
        var decision = policy.decide(request, candidate.getGeneratorAnswerIndex(), evaluation);
        if (prepared != null && decision.status() != QuestionVerificationStatus.UNVERIFIED) {
            var check = prepared.deterministicCheck();
            if (check != null && !"NOT_APPLICABLE".equals(check.status())
                    && (!"UNIQUE_MATCH".equals(check.status()) || !check.supportedOptionIndices().equals(List.of(candidate.getGeneratorAnswerIndex()))
                    || !check.supportedOptionIndices().equals(evaluation.assessment().supportedOptionIndices()))) {
                var reasons = new ArrayList<>(decision.reasonCodes()); reasons.add("DETERMINISTIC_CONFLICT");
                decision = new QuestionVerificationDecision(QuestionVerificationStatus.FAIL, decision.relevanceScore(), decision.hasValidEvidence(), reasons, evaluation);
            }
        }
        boolean known = decision.status() != QuestionVerificationStatus.UNVERIFIED;
        var assessment = known ? evaluation.assessment() : null;
        List<OptionJudgment> judgments = known ? assessment.optionAssessments().stream()
                .map(o -> new OptionJudgment(o.index(), o.verdict().name(), clean(o.reason(), 1000))).toList() : List.of();
        Map<String, QuestionVerificationRequest.Evidence> evidence = new HashMap<>();
        request.evidence().forEach(e -> evidence.put(e.id(), e));
        List<EvidenceReference> references = known ? assessment.evidenceReferences().stream().map(ref -> {
            var source = evidence.get(ref.evidenceId());
            // Intentionally omit image bytes, source value, quotation and observation text.
            return new EvidenceReference(clean(ref.evidenceId(), 100), ref.evidenceType().name(), ref.scope().name(),
                    ref.optionIndex(), source.source().name(), clean(source.sourceReference(), 200));
        }).toList() : List.of();
        List<String> reasons = decision.reasonCodes().stream().map(VerificationStoredTextSanitizer::code).distinct().toList();
        var detail = new AttemptDetail(decision.status(), known ? decision.relevanceScore() : null,
                known ? decision.hasValidEvidence() : null, known ? assessment.premiseValid() : null,
                known ? assessment.contradiction() : null, known ? assessment.unsupportedAssertion() : null,
                known ? assessment.answerUnique() : null, known ? assessment.supportedOptionIndices() : List.of(),
                judgments, references, known ? clean(assessment.reason(), 1000) : null, reasons,
                known ? null : reasons.get(0), evaluation == null ? "OPENAI" : clean(evaluation.provider(), 40),
                evaluation == null ? null : clean(evaluation.requestedModel(), 160),
                evaluation == null ? null : clean(evaluation.responseModel(), 160), resources.version());
        int number = attempts.findFirstByCandidate_IdOrderByAttemptNumberDesc(candidate.getId())
                .map(a -> a.getAttemptNumber() + 1).orElse(1);
        attempts.saveAndFlush(new QuestionVerificationAttempt(candidate, number, detail,
                json(detail.independentAnswerIndices()), json(judgments), json(references), json(reasons)));
        if (prepared != null) contextDb.update("INSERT INTO verification_attempt_contexts(candidate_key,attempt_number,consent_id,snapshot_hash,trace_json,deterministic_json) VALUES (?,?,?,?,?,?)",
                candidateId, number, prepared.consentId(), prepared.snapshotHash(), json(prepared.traces()), json(prepared.deterministicCheck()));
        return number;
    }
    /** Records a real publication, not a client-controlled boolean. No Questions are created here. */
    @Transactional
    public void markSelected(Long userId, String candidateId, Long questionId) {
        var candidate = candidates.lockOwned(candidateId, userId).orElseThrow(QuestionVerificationPersistenceService::notFound);
        var session = candidate.getJob().getTrainingSession();
        if (session == null || candidate.isSelected()) throw conflict();
        var latest = attempts.findFirstByCandidate_IdOrderByAttemptNumberDesc(candidate.getId()).orElseThrow(QuestionVerificationPersistenceService::conflict);
        if (latest.getStatus() != QuestionVerificationStatus.PASS) throw conflict();
        var question = questions.findByIdAndTrainingSession_IdAndTrainingSession_Photo_User_Id(questionId, session.getId(), userId)
                .orElseThrow(QuestionVerificationPersistenceService::notFound);
        try {
            if (question.getFormat() != Question.Format.MULTIPLE_CHOICE || !candidate.getQuestionText().equals(question.getContent())
                    || !mapper.readTree(candidate.getOptionsJson()).equals(mapper.readTree(question.getOptionsJson()))
                    || !mapper.readTree(question.getAnswerKey()).path("correctOptionIndex").isInt()
                    || mapper.readTree(question.getAnswerKey()).path("correctOptionIndex").intValue() != candidate.getGeneratorAnswerIndex()) throw conflict();
        } catch (JsonProcessingException | NullPointerException e) { throw conflict(); }
        candidate.select(question);
    }
    private TrainingSession ownedSession(Long userId, Long sessionId, Long albumId) {
        var session = sessions.findByIdAndPhoto_User_Id(sessionId, userId).orElseThrow(QuestionVerificationPersistenceService::notFound);
        if (session.getPhoto().getAlbum() == null || !albumId.equals(session.getPhoto().getAlbum().getId())) throw notFound();
        return session;
    }
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Verification projection serialization failed"); }
    }
    private static void key(String value) { if (value == null || !value.matches("[A-Za-z0-9_-]{1,100}") || unsafe(value)) throw invalid(); }
    private static ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_NOT_FOUND", "검증 기록을 찾을 수 없습니다."); }
    private static ApiException invalid() { return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_INPUT", "검증 입력이 저장 후보와 일치하지 않거나 올바르지 않습니다."); }
    private static ApiException conflict() { return new ApiException(HttpStatus.CONFLICT, "VERIFICATION_STATE_CONFLICT", "검증 기록의 연결 또는 선택 상태를 확인하세요."); }
}
