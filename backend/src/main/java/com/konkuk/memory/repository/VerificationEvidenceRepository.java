package com.konkuk.memory.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import java.sql.*;
import java.time.*;
import java.util.*;

/** JDBC participates in the existing JPA transaction manager, as in delayed-recall storage. */
@Repository
public class VerificationEvidenceRepository {
    public record MetadataSource(long photoId, String originalHash, String locationSource, String locationHash,
                                 String precision, String extractorVersion, LocalDateTime exifTakenAt, String legacyTakenAtHash) {
        public MetadataSource(long photoId, String originalHash, String locationSource, String locationHash, String precision, String version) {
            this(photoId, originalHash, locationSource, locationHash, precision, version, null, null);
        }
    }
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    public VerificationEvidenceRepository(JdbcTemplate db, ObjectMapper mapper) { this.db = db; this.mapper = mapper; }
    public boolean lockOwnedAlbum(long user, long album) {
        return !db.queryForList("SELECT id FROM albums WHERE id=? AND user_id=? FOR UPDATE", Long.class, album, user).isEmpty();
    }
    public Optional<ConsentView> consent(long user, long album) {
        var rows = db.query("SELECT * FROM verification_ai_consents WHERE user_id=? AND album_id=? ORDER BY id DESC LIMIT 1",
                (rs, n) -> new ConsentView(rs.getLong("id"), rs.getString("provider"), rs.getString("purpose"),
                        rs.getString("consent_version"), rs.getString("notice_hash"), scopes(rs.getString("scopes_json")), photoIds(rs.getString("photo_ids_json")),
                        rs.getTimestamp("granted_at").toInstant(), instant(rs, "revoked_at"), rs.getTimestamp("revoked_at") == null), user, album);
        return rows.stream().findFirst();
    }
    public long insertConsent(long user, long album, String version, String hash, Set<DataScope> scopes, Set<Long> photoIds) {
        db.update("UPDATE verification_ai_consents SET revoked_at=GREATEST(granted_at,?) WHERE user_id=? AND album_id=? AND revoked_at IS NULL", Timestamp.from(Instant.now()), user, album);
        return insert("INSERT INTO verification_ai_consents(user_id,album_id,provider,purpose,consent_version,notice_hash,scopes_json,photo_ids_json,granted_at) VALUES (?,?,'OPENAI','QUESTION_GROUNDING',?,?,?,?,?)",
                user, album, version, hash, json(scopes.stream().sorted().toList()), json(photoIds.stream().sorted().toList()), Timestamp.from(Instant.now()));
    }
    public Set<Long> ownedPhotoIds(long user, long album) {
        return Set.copyOf(db.queryForList("SELECT p.id FROM photos p JOIN albums a ON a.id=p.album_id WHERE p.album_id=? AND p.user_id=? AND a.user_id=? LIMIT 1001", Long.class, album, user, user));
    }
    public boolean revokeConsent(long user, long album, long id) {
        if (db.queryForObject("SELECT COUNT(*) FROM verification_ai_consents WHERE id=? AND user_id=? AND album_id=?", Long.class, id, user, album) == 0) return false;
        db.update("UPDATE verification_ai_consents SET revoked_at=COALESCE(revoked_at,GREATEST(granted_at,?)) WHERE id=? AND user_id=? AND album_id=?", Timestamp.from(Instant.now()), id, user, album);
        return true;
    }
    public Optional<ConfirmationView> confirmation(long photo) {
        return db.query("SELECT c.* FROM verification_photo_confirmations c JOIN photos p ON p.id=c.photo_id WHERE c.photo_id=? AND c.user_id=p.user_id ORDER BY c.revision DESC LIMIT 1", (rs, n) ->
                new ConfirmationView(rs.getLong("id"), photo, rs.getInt("revision"), rs.getObject("taken_on", LocalDate.class),
                        rs.getString("region_text"), strings(rs.getString("facts_json")), rs.getString("content_hash"),
                        rs.getTimestamp("confirmed_at").toInstant(), rs.getBoolean("withdrawn")), photo).stream().findFirst();
    }
    public ConfirmationView insertConfirmation(long user, long photo, int revision, LocalDate date, String region,
                                               List<String> facts, String hash, boolean withdrawn) {
        insert("INSERT INTO verification_photo_confirmations(photo_id,user_id,revision,taken_on,region_text,facts_json,content_hash,confirmed_at,withdrawn) VALUES (?,?,?,?,?,?,?,?,?)",
                photo, user, revision, date == null ? null : java.sql.Date.valueOf(date), region, json(facts), hash, Timestamp.from(Instant.now()), withdrawn);
        return confirmation(photo).orElseThrow();
    }
    public Optional<MetadataSource> metadata(long photo) {
        return db.query("SELECT * FROM verification_photo_metadata WHERE photo_id=?", (rs, n) -> new MetadataSource(photo,
                rs.getString("original_hash"), rs.getString("location_source"), rs.getString("location_hash"),
                rs.getString("location_precision"), rs.getString("extractor_version"), rs.getObject("exif_taken_at", LocalDateTime.class), rs.getString("legacy_taken_at_hash")), photo).stream().findFirst();
    }
    public void insertMetadata(MetadataSource source) {
        db.update("INSERT INTO verification_photo_metadata(photo_id,original_hash,location_source,location_hash,location_precision,extractor_version,exif_taken_at,legacy_taken_at_hash,captured_at) VALUES (?,?,?,?,?,?,?,?,?)",
                source.photoId(), source.originalHash(), source.locationSource(), source.locationHash(), source.precision(), source.extractorVersion(), source.exifTakenAt(), source.legacyTakenAtHash(), Timestamp.from(Instant.now()));
    }
    private long insert(String sql, Object... args) {
        var keys = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
    public String json(Object value) {
        try { return mapper.writer().with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("Evidence encoding failed"); }
    }
    private List<String> strings(String value) {
        try { return mapper.readValue(value, new TypeReference<List<String>>() {}); } catch (Exception e) { throw new IllegalStateException("Invalid stored evidence"); }
    }
    private Set<DataScope> scopes(String value) {
        try { return Set.copyOf(mapper.readValue(value, new TypeReference<List<DataScope>>() {})); } catch (Exception e) { throw new IllegalStateException("Invalid stored consent"); }
    }
    private Set<Long> photoIds(String value) {
        try { return Set.copyOf(mapper.readValue(value, new TypeReference<List<Long>>() {})); } catch (Exception e) { throw new IllegalStateException("Invalid stored consent scope"); }
    }
    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column); return t == null ? null : t.toInstant();
    }
}
