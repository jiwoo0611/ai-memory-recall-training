package com.konkuk.memory.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationHistoryDtos.*;
import com.konkuk.memory.entity.*;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class QuestionVerificationQueryService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate privacyDb;
    private final QuestionVerificationJobRepository jobs;
    private final QuestionVerificationCandidateRepository candidates;
    private final QuestionVerificationAttemptRepository attempts;
    private final ObjectMapper mapper;
    public QuestionVerificationQueryService(QuestionVerificationJobRepository jobs, QuestionVerificationCandidateRepository candidates,
            QuestionVerificationAttemptRepository attempts, ObjectMapper mapper) {
        this.jobs = jobs; this.candidates = candidates; this.attempts = attempts; this.mapper = mapper;
    }
    public PageView<CandidateView> list(Long userId, String jobId, int page, int size) {
        var job = job(userId, jobId);
        var results = candidates.findByJob_Id(job.getId(), page(page, size, "id"));
        boolean released = released(job);
        return new PageView<>(results.map(c -> view(c, released)).getContent(), page, size, results.getTotalElements());
    }
    public CandidateView get(Long userId, String candidateId) {
        var c = candidate(userId, candidateId); return view(c, released(c.getJob()));
    }
    public PageView<AttemptView> history(Long userId, String candidateId, int page, int size) {
        var c = candidate(userId, candidateId);
        var results = attempts.findByCandidate_Id(c.getId(), page(page, size, "attemptNumber"));
        boolean released = released(c.getJob());
        return new PageView<>(results.map(a -> attemptView(a, released)).getContent(), page, size, results.getTotalElements());
    }
    public Statistics statistics(Long userId, String jobId) {
        var job = job(userId, jobId);
        // Aggregate failure reasons can reveal answers for a single candidate; same release gate as details.
        if (!released(job)) throw new ApiException(HttpStatus.FORBIDDEN, "VERIFICATION_DETAILS_LOCKED", "훈련 완료 후 검증 통계를 확인할 수 있습니다.");
        var latest = attempts.latestForJob(job.getId());
        long total = candidates.countByJob_Id(job.getId());
        long pass = count(latest, QuestionVerificationStatus.PASS);
        long fail = count(latest, QuestionVerificationStatus.FAIL);
        long unverified = count(latest, QuestionVerificationStatus.UNVERIFIED);
        long evaluated = pass + fail;
        Map<VerificationQuestionType, Counts> byType = new EnumMap<>(VerificationQuestionType.class);
        for (var type : VerificationQuestionType.values()) {
            var typed = latest.stream().filter(a -> a.getCandidate().getQuestionType() == type).toList();
            long n = candidates.countByJob_IdAndQuestionType(job.getId(), type);
            byType.put(type, new Counts(n, n - typed.size(), count(typed, QuestionVerificationStatus.PASS),
                    count(typed, QuestionVerificationStatus.FAIL), count(typed, QuestionVerificationStatus.UNVERIFIED)));
        }
        Map<String, Long> reasons = new TreeMap<>();
        latest.stream().filter(a -> a.getStatus() == QuestionVerificationStatus.FAIL).forEach(a ->
                new HashSet<>(a.details(mapper).reasonCodes()).forEach(code -> reasons.merge(code, 1L, Long::sum)));
        var average = latest.stream().filter(a -> a.getStatus() != QuestionVerificationStatus.UNVERIFIED)
                .mapToInt(QuestionVerificationAttempt::getRelevanceScore).average();
        return new Statistics(jobId, "LATEST_ATTEMPT_PER_CANDIDATE; RATES_ARE_FRACTIONS_0_TO_1", total,
                attempts.countForJob(job.getId()), total - latest.size(), pass, fail, unverified, evaluated,
                rate(pass, total), rate(pass, evaluated), average.isPresent() ? average.getAsDouble() : null, byType, reasons);
    }
    private CandidateView view(QuestionVerificationCandidate c, boolean released) {
        CandidateDetail detail = null;
        if (released) {
            try {
                detail = new CandidateDetail(c.getQuestionType(), c.getQuestionText(),
                        mapper.readValue(c.getOptionsJson(), new TypeReference<List<String>>() {}), c.getGeneratorAnswerIndex(),
                        c.getGenerationQualityScore(), c.isSelected(), c.getSelectedQuestion() == null ? null : c.getSelectedQuestion().getId(),
                        attempts.findFirstByCandidate_IdOrderByAttemptNumberDesc(c.getId()).map(a -> attemptView(a, true)).orElse(null));
            } catch (java.io.IOException e) { throw new IllegalStateException("Invalid stored candidate projection"); }
        }
        return new CandidateView(c.getCandidateKey(), c.getJob().getJobKey(), c.getCreatedAt(), released, detail);
    }
    private AttemptView attemptView(QuestionVerificationAttempt a, boolean released) {
        return new AttemptView(a.getAttemptNumber(), a.getEvaluatedAt(), released, released ? a.details(mapper) : null);
    }
    private boolean released(QuestionVerificationJob job) {
        var s = job.getTrainingSession();
        return s != null && s.getStatus() == TrainingSession.Status.COMPLETED && s.getCompletedAt() != null
                && !hasActiveCopy(job.getUser().getId(), job.getJobKey())
                && Objects.equals(s.getPhoto().getUser().getId(), job.getUser().getId())
                && s.getPhoto().getAlbum() != null && Objects.equals(s.getPhoto().getAlbum().getId(), job.getAlbum().getId());
    }
    private boolean hasActiveCopy(Long user, String job) {
        // Include other albums and independent jobs: an old result must not reveal a live duplicate.
        Integer active = privacyDb.queryForObject("SELECT COUNT(*) FROM training_sessions s JOIN photos p ON p.id=s.photo_id JOIN questions q ON q.training_session_id=s.id WHERE p.user_id=? AND s.status IN ('CREATED','GENERATING_QUESTIONS','IN_PROGRESS') AND EXISTS (SELECT 1 FROM question_verification_candidates c JOIN question_verification_jobs j ON j.id=c.job_id WHERE j.job_key=? AND c.question_text=q.content AND c.options_json=q.options_json)", Integer.class,user,job);
        return active != null && active > 0;
    }
    private QuestionVerificationJob job(Long user, String key) { return jobs.findByJobKeyAndUser_Id(key, user).orElseThrow(QuestionVerificationQueryService::notFound); }
    private QuestionVerificationCandidate candidate(Long user, String key) { return candidates.findByCandidateKeyAndJob_User_Id(key, user).orElseThrow(QuestionVerificationQueryService::notFound); }
    private static ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_NOT_FOUND", "검증 기록을 찾을 수 없습니다."); }
    private static Pageable page(int page, int size, String field) {
        if (page < 0 || size < 1 || size > 100) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "page >= 0, size 1~100 범위를 사용하세요.");
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, field));
    }
    private static long count(List<QuestionVerificationAttempt> list, QuestionVerificationStatus status) { return list.stream().filter(a -> a.getStatus() == status).count(); }
    private static Double rate(long numerator, long denominator) { return denominator == 0 ? null : (double) numerator / denominator; }
}
