CREATE TABLE verification_job_runs (
    job_key VARCHAR(100) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    album_id BIGINT NOT NULL,
    request_key VARCHAR(100) NOT NULL,
    status VARCHAR(40) NOT NULL,
    reason_code VARCHAR(100),
    rounds INT NOT NULL DEFAULT 0,
    calls INT NOT NULL DEFAULT 0,
    session_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, album_id, request_key),
    FOREIGN KEY (job_key) REFERENCES question_verification_jobs(job_key) ON DELETE CASCADE
);
CREATE TABLE verification_candidate_payloads (
    candidate_key VARCHAR(100) PRIMARY KEY,
    payload_json TEXT NOT NULL,
    local_reason VARCHAR(100),
    FOREIGN KEY (candidate_key) REFERENCES question_verification_candidates(candidate_key) ON DELETE CASCADE
);
CREATE TABLE verification_attempt_contexts (
    candidate_key VARCHAR(100) NOT NULL,
    attempt_number INT NOT NULL,
    consent_id BIGINT,
    snapshot_hash VARCHAR(64),
    trace_json TEXT NOT NULL,
    deterministic_json TEXT NOT NULL,
    PRIMARY KEY (candidate_key, attempt_number),
    FOREIGN KEY (candidate_key) REFERENCES question_verification_candidates(candidate_key) ON DELETE CASCADE
);
CREATE TABLE verification_retrain_links (
    source_session_id BIGINT NOT NULL,
    target_session_id BIGINT NOT NULL,
    PRIMARY KEY (source_session_id, target_session_id),
    FOREIGN KEY (source_session_id) REFERENCES training_sessions(id) ON DELETE CASCADE,
    FOREIGN KEY (target_session_id) REFERENCES training_sessions(id) ON DELETE CASCADE
);
