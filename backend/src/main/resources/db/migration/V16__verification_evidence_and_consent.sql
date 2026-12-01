-- No legacy user is opted in. No existing photo/recall data is backfilled as confirmed fact.
CREATE TABLE verification_ai_consents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    album_id BIGINT NOT NULL,
    provider VARCHAR(30) NOT NULL,
    purpose VARCHAR(50) NOT NULL,
    consent_version VARCHAR(40) NOT NULL,
    notice_hash VARCHAR(64) NOT NULL,
    scopes_json TEXT NOT NULL,
    photo_ids_json TEXT NOT NULL,
    granted_at TIMESTAMP(6) NOT NULL,
    revoked_at TIMESTAMP(6),
    CONSTRAINT fk_vec_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_vec_album FOREIGN KEY (album_id) REFERENCES albums(id) ON DELETE CASCADE,
    CONSTRAINT ck_vec_provider CHECK (provider = 'OPENAI'),
    CONSTRAINT ck_vec_purpose CHECK (purpose = 'QUESTION_GROUNDING'),
    CONSTRAINT ck_vec_revocation CHECK (revoked_at IS NULL OR revoked_at >= granted_at)
);
CREATE INDEX idx_vec_latest ON verification_ai_consents(user_id, album_id, id);

CREATE TABLE verification_photo_confirmations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    photo_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    revision INT NOT NULL,
    taken_on DATE,
    region_text VARCHAR(100),
    facts_json TEXT NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    confirmed_at TIMESTAMP(6) NOT NULL,
    withdrawn BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT fk_vef_photo FOREIGN KEY (photo_id) REFERENCES photos(id) ON DELETE CASCADE,
    CONSTRAINT fk_vef_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT uk_vef_revision UNIQUE (photo_id, revision),
    CONSTRAINT ck_vef_revision CHECK (revision > 0)
);

CREATE TABLE verification_photo_metadata (
    photo_id BIGINT PRIMARY KEY,
    original_hash VARCHAR(64) NOT NULL,
    location_source VARCHAR(30) NOT NULL,
    location_hash VARCHAR(64),
    location_precision VARCHAR(40) NOT NULL,
    extractor_version VARCHAR(40) NOT NULL,
    exif_taken_at TIMESTAMP(6),
    legacy_taken_at_hash VARCHAR(64),
    captured_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_vem_photo FOREIGN KEY (photo_id) REFERENCES photos(id) ON DELETE CASCADE,
    CONSTRAINT ck_vem_source CHECK (location_source IN ('NONE','EXIF_GPS','KAKAO_REGION'))
);
