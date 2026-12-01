-- Standalone storage only. Does not enable or invoke either AI provider.
CREATE TABLE question_verification_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    job_key VARCHAR(100) NOT NULL,
    user_id BIGINT NOT NULL,
    album_id BIGINT NOT NULL,
    training_session_id BIGINT,
    session_bound BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uk_qv_job_key UNIQUE (job_key),
    CONSTRAINT fk_qv_job_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_qv_job_album FOREIGN KEY (album_id) REFERENCES albums(id) ON DELETE CASCADE,
    CONSTRAINT fk_qv_job_session FOREIGN KEY (training_session_id) REFERENCES training_sessions(id) ON DELETE SET NULL,
    CONSTRAINT ck_qv_job_binding CHECK (training_session_id IS NULL OR session_bound = TRUE)
);
CREATE INDEX idx_qv_job_owner ON question_verification_jobs(user_id, id);

CREATE TABLE question_verification_candidates (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    candidate_key VARCHAR(100) NOT NULL,
    job_id BIGINT NOT NULL,
    question_type VARCHAR(30) NOT NULL,
    question_text TEXT NOT NULL,
    options_json TEXT NOT NULL,
    generator_answer_index INT NOT NULL,
    generation_quality_score INT,
    selected BOOLEAN NOT NULL DEFAULT FALSE,
    selected_question_id BIGINT,
    CONSTRAINT uk_qv_candidate_key UNIQUE (candidate_key),
    CONSTRAINT uk_qv_selected_question UNIQUE (selected_question_id),
    CONSTRAINT fk_qv_candidate_job FOREIGN KEY (job_id) REFERENCES question_verification_jobs(id) ON DELETE CASCADE,
    CONSTRAINT fk_qv_selected_question FOREIGN KEY (selected_question_id) REFERENCES questions(id) ON DELETE SET NULL,
    CONSTRAINT ck_qv_candidate_type CHECK (question_type IN ('PHOTO_DIRECT','METADATA','RECALL_GUIDED')),
    CONSTRAINT ck_qv_generator_answer CHECK (generator_answer_index BETWEEN 0 AND 3),
    CONSTRAINT ck_qv_selection CHECK (selected = TRUE OR selected_question_id IS NULL)
);
CREATE INDEX idx_qv_candidate_job ON question_verification_candidates(job_id, id);

CREATE TABLE question_verification_attempts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    candidate_id BIGINT NOT NULL,
    attempt_number INT NOT NULL,
    evaluated_at TIMESTAMP(6) NOT NULL,
    status VARCHAR(30) NOT NULL,
    relevance_score INT,
    valid_evidence BOOLEAN,
    premise_valid BOOLEAN,
    contradiction BOOLEAN,
    unsupported_assertion BOOLEAN,
    answer_unique BOOLEAN,
    supported_indices_json TEXT NOT NULL,
    option_judgments_json TEXT NOT NULL,
    evidence_references_json TEXT NOT NULL,
    reason_text TEXT,
    reason_codes_json TEXT NOT NULL,
    error_code VARCHAR(64),
    provider VARCHAR(40),
    requested_model VARCHAR(160),
    response_model VARCHAR(160),
    criteria_version VARCHAR(100) NOT NULL,
    CONSTRAINT fk_qv_attempt_candidate FOREIGN KEY (candidate_id) REFERENCES question_verification_candidates(id) ON DELETE CASCADE,
    CONSTRAINT uk_qv_attempt_number UNIQUE (candidate_id, attempt_number),
    CONSTRAINT ck_qv_attempt_number CHECK (attempt_number > 0),
    CONSTRAINT ck_qv_attempt_status CHECK (status IN ('PASS','FAIL','UNVERIFIED')),
    CONSTRAINT ck_qv_attempt_score CHECK (
        (status = 'UNVERIFIED' AND relevance_score IS NULL AND valid_evidence IS NULL
          AND premise_valid IS NULL AND contradiction IS NULL AND unsupported_assertion IS NULL AND answer_unique IS NULL)
        OR (status IN ('PASS','FAIL') AND relevance_score IS NOT NULL AND relevance_score BETWEEN 1 AND 5
          AND valid_evidence IS NOT NULL AND premise_valid IS NOT NULL AND contradiction IS NOT NULL
          AND unsupported_assertion IS NOT NULL AND answer_unique IS NOT NULL)),
    CONSTRAINT ck_qv_attempt_pass CHECK (status <> 'PASS' OR
        (relevance_score >= 4 AND valid_evidence = TRUE AND premise_valid = TRUE AND contradiction = FALSE
          AND unsupported_assertion = FALSE AND answer_unique = TRUE))
);
CREATE INDEX idx_qv_attempt_latest ON question_verification_attempts(candidate_id, attempt_number);
