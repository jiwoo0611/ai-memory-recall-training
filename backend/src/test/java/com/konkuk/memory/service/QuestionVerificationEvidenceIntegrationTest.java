package com.konkuk.memory.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.konkuk.memory.controller.VerificationPrivacyController;
import com.konkuk.memory.dto.PhotoMetadata;
import com.konkuk.memory.dto.verification.*;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.*;
import com.konkuk.memory.dto.verification.VerificationPrivacyDtos.*;
import com.konkuk.memory.entity.*;
import com.konkuk.memory.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.http.MediaType;
import java.time.*;
import java.util.*;
import static com.konkuk.memory.service.VerificationPhase3Fixtures.*;
import static com.konkuk.memory.dto.verification.VerificationEvidenceDtos.PreparationStatus.*;
import static com.konkuk.memory.dto.verification.VerificationPrivacyDtos.DataScope.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;

@SpringBootTest(classes = QuestionVerificationEvidenceIntegrationTest.TestApp.class)
@AutoConfigureMockMvc @ActiveProfiles("test")
class QuestionVerificationEvidenceIntegrationTest {
    static final String DB = "jdbc:h2:mem:qv_phase3_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000";
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> DB); p.add("spring.datasource.username", () -> "sa"); p.add("spring.datasource.password", () -> "");
        p.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        p.add("spring.flyway.url", () -> DB); p.add("spring.flyway.user", () -> "sa"); p.add("spring.flyway.password", () -> "");
        p.add("spring.flyway.enabled", () -> "true"); p.add("spring.flyway.clean-disabled", () -> "true");
        p.add("spring.jpa.hibernate.ddl-auto", () -> "validate"); p.add("spring.sql.init.mode", () -> "never");
        p.add("app.ai.question-verification.enabled", () -> "false"); p.add("app.ai.question-verification.api-key", () -> ""); p.add("app.ai.question-verification.model", () -> "");
    }
    @Configuration
    @Import({QuestionVerificationHistoryIntegrationTest.TestApp.class, VerificationEvidenceRepository.class,
            VerificationOwnershipService.class, AiProcessingConsentService.class, PhotoConfirmationService.class,
            VerificationPrivacyController.class, VerificationEvidenceCatalog.class, VerificationImagePreparer.class,
            VerificationDeterministicMetadataPolicy.class, QuestionVerificationEvidenceService.class,
            PhotoQueryService.class, VerificationPhotoMetadataRecorder.class})
    static class TestApp {
        @Bean FileStorageService fileStorageService() { return mock(FileStorageService.class); }
    }
    @Autowired QuestionVerificationEvidenceService adapter;
    @Autowired AiProcessingConsentService consents;
    @Autowired PhotoConfirmationService confirmations;
    @Autowired VerificationEvidenceCatalog catalog;
    @Autowired VerificationEvidenceRepository evidence;
    @Autowired VerificationPhotoMetadataRecorder recorder;
    @Autowired QuestionVerificationPersistenceService writes;
    @Autowired UserRepository users;
    @Autowired AlbumRepository albums;
    @Autowired PhotoRepository photos;
    @Autowired FileStorageService storage;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    long owner, other, albumId, photoId;
    String jobId, key;
    Map<String, byte[]> originals;
    @BeforeEach void setup() throws Exception {
        reset(storage); originals = new HashMap<>(); byte[] bytes = png(6,4); key = "private-storage-" + UUID.randomUUID(); originals.put(key,bytes);
        new TransactionTemplate(transactions).executeWithoutResult(t -> {
            var user = users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","fixture","owner")); owner = user.getId();
            other = users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","fixture","other")).getId();
            var album = albums.saveAndFlush(new Album(user,"fixture")); albumId = album.getId();
            var photo = new Photo(user,album,key,"private-name.png","image/png",bytes.length);
            photo.updateAiClues("GEMINI_INFERRED_NOT_EVIDENCE"); photo.confirmMetadata(LocalDate.of(2000,1,1),"LEGACY_CONFIRMATION_NOT_EVIDENCE");
            photoId = photos.saveAndFlush(photo).getId();
        });
        when(storage.loadBounded(anyString(),anyInt())).thenAnswer(call -> {
            byte[] value = originals.get(call.getArgument(0)); if(value==null) throw new java.io.IOException("fixture missing"); return value.clone();
        });
        jobId = "job-"+UUID.randomUUID(); writes.createJob(owner,jobId,albumId,null);
    }
    ConsentView grant(DataScope... scopes) {
        var policy = consents.get(owner,albumId); var allowed = EnumSet.of(QUESTION_AND_OPTIONS,scopes);
        return consents.grant(owner,albumId,new ConsentGrant(policy.version(),policy.noticeHash(),allowed,true));
    }
    String candidate(VerificationQuestionType type) { return candidate(type,"어떤 항목이 근거와 일치하나요?",List.of("공원","학교","바다","집")); }
    String candidate(VerificationQuestionType type,String question,List<String> options) {
        String id = "candidate-"+UUID.randomUUID();
        writes.registerCandidate(owner,jobId,new QuestionVerificationRequest(id,type,question,options,List.of()),0,91); return id;
    }
    List<PhotoSelection> selected() { return List.of(new PhotoSelection(photoId,null,null)); }
    PreparationResult prepare(String id) { return adapter.prepare(owner,id,selected()); }
    String path(String suffix) { return "/api/albums/"+albumId+suffix; }
    @Test void migratesOnlyTheRandomH2AndStartsWithNoAutomaticConsent() {
        assertThat(db.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version='16' AND success=TRUE",Integer.class)).isEqualTo(1);
        assertThat(consents.get(owner,albumId).consent()).isNull();
        assertThat(prepare(candidate(VerificationQuestionType.PHOTO_DIRECT)).status()).isEqualTo(CONSENT_REQUIRED); verifyNoInteractions(storage);
    }
    @Test void photoRequestUsesOnlyOriginalPreparedPixelsAndSafeReferences() throws Exception {
        var ordered=new LinkedHashMap<String,Object>();ordered.put("z",1);ordered.put("a",2);
        assertThat(evidence.json(ordered)).isEqualTo(evidence.json(Map.of("a",2,"z",1)));
        grant(PHOTO_PIXELS); var prepared = prepare(candidate(VerificationQuestionType.PHOTO_DIRECT));
        assertThat(prepared.status()).isEqualTo(READY); var body = mapper.writeValueAsString(prepared.prepared().request());
        assertThat(body).doesNotContain("GEMINI_INFERRED", "LEGACY_CONFIRMATION", key, "private-name", "qualityScore", "generatorAnswer", "answerKey", "http://", "https://");
        assertThat(prepared.prepared().request().evidence()).hasSize(1);
        assertThat(prepared.prepared().request().evidence().get(0).source()).isEqualTo(QuestionVerificationRequest.Source.ORIGINAL_PHOTO);
        assertThat(prepared.prepared().traces().get(0).originalHash()).isEqualTo(VerificationHash.sha256(originals.get(key)));
        assertThat(adapter.revalidate(owner,prepared.prepared()).status()).isEqualTo(READY);
    }
    @Test void wrongScopeBlocksBeforeFileRead() {
        grant(USER_CONFIRMED_INFO); assertThat(prepare(candidate(VerificationQuestionType.PHOTO_DIRECT)).status()).isEqualTo(CONSENT_SCOPE_DENIED); verifyNoInteractions(storage);
    }
    @Test void revocationBlocksNewAndPreviouslyPreparedRequests() {
        var consent = grant(PHOTO_PIXELS); var id = candidate(VerificationQuestionType.PHOTO_DIRECT); var ready = prepare(id);
        consents.revoke(owner,albumId,consent.id()); clearInvocations(storage);
        assertThat(prepare(id).status()).isEqualTo(CONSENT_REQUIRED); assertThat(adapter.revalidate(owner,ready.prepared()).status()).isEqualTo(CONSENT_REQUIRED);
        verifyNoInteractions(storage); assertThat(consents.get(owner,albumId).consent().revokedAt()).isNotNull();
    }
    @Test void regrantCreatesNewConsentAndDoesNotReviveAnOldPreparedSnapshot() {
        var first = grant(PHOTO_PIXELS); var ready = prepare(candidate(VerificationQuestionType.PHOTO_DIRECT));
        var next = grant(PHOTO_PIXELS); assertThat(next.id()).isNotEqualTo(first.id());
        assertThat(adapter.revalidate(owner,ready.prepared()).status()).isEqualTo(EVIDENCE_STALE);
    }
    @Test void photosAddedAfterConsentRequireNewExplicitGrant() throws Exception {
        grant(PHOTO_PIXELS);var id=candidate(VerificationQuestionType.PHOTO_DIRECT);byte[] bytes=png(2,2);String later="later-"+UUID.randomUUID();originals.put(later,bytes);
        long added=new TransactionTemplate(transactions).execute(t->photos.saveAndFlush(new Photo(users.findById(owner).orElseThrow(),albums.findById(albumId).orElseThrow(),later,"later.png","image/png",bytes.length)).getId());
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(added,null,null))).status()).isEqualTo(CONSENT_SCOPE_DENIED);verifyNoInteractions(storage);
        grant(PHOTO_PIXELS);assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(added,null,null))).status()).isEqualTo(READY);
    }
    @Test void revocationWhilePreparingImageIsCheckedAgainBeforeReturning() throws Exception {
        var consent=grant(PHOTO_PIXELS);var id=candidate(VerificationQuestionType.PHOTO_DIRECT);
        when(storage.loadBounded(eq(key),anyInt())).thenAnswer(call->{consents.revoke(owner,albumId,consent.id());return originals.get(key).clone();});
        assertThat(prepare(id).status()).isEqualTo(CONSENT_REQUIRED);
    }
    @Test void metadataChangesWhilePreparingImageInvalidateSnapshot() throws Exception {
        grant(PHOTO_PIXELS);var id=candidate(VerificationQuestionType.PHOTO_DIRECT);
        when(storage.loadBounded(eq(key),anyInt())).thenAnswer(call->{db.update("UPDATE photos SET metadata_location='changed' WHERE id=?",photoId);return originals.get(key).clone();});
        assertThat(prepare(id).status()).isEqualTo(EVIDENCE_STALE);
    }
    @Test void anotherUsersCandidateAndPhotosNeverReachStorage() {
        grant(PHOTO_PIXELS); var id = candidate(VerificationQuestionType.PHOTO_DIRECT);
        assertThat(adapter.prepare(other,id,selected()).status()).isEqualTo(OWNERSHIP_MISMATCH);
        long foreign = new TransactionTemplate(transactions).execute(t -> {
            var user = users.findById(other).orElseThrow(); var album = albums.saveAndFlush(new Album(user,"other"));
            return photos.saveAndFlush(new Photo(user,album,"other-key","other.png","image/png",1)).getId();
        });
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(photoId,null,null),new PhotoSelection(foreign,null,null))).status()).isEqualTo(OWNERSHIP_MISMATCH);
        verifyNoInteractions(storage);
    }
    @Test void anotherOwnedAlbumPhotoIsAlsoRejected() {
        grant(PHOTO_PIXELS); var id = candidate(VerificationQuestionType.PHOTO_DIRECT);
        long wrongAlbum = new TransactionTemplate(transactions).execute(t -> {
            var user=users.findById(owner).orElseThrow();var album=albums.saveAndFlush(new Album(user,"second"));
            return photos.saveAndFlush(new Photo(user,album,"second-key","second.png","image/png",1)).getId();
        });
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(wrongAlbum,null,null))).status()).isEqualTo(OWNERSHIP_MISMATCH); verifyNoInteractions(storage);
    }
    @Test void forgedOrStaleRevisionIsNeverUsedAsAuthority() {
        grant(PHOTO_PIXELS); var id=candidate(VerificationQuestionType.PHOTO_DIRECT);
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(photoId,"0".repeat(64),null))).status()).isEqualTo(EVIDENCE_STALE);
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(photoId,null,99))).status()).isEqualTo(EVIDENCE_STALE); verifyNoInteractions(storage);
    }
    @Test void duplicateAndOversizedSelectionsAreRejected() {
        var id=candidate(VerificationQuestionType.PHOTO_DIRECT);
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(photoId,null,null),new PhotoSelection(photoId,null,null))).status()).isEqualTo(INVALID_INPUT);
        assertThat(adapter.prepare(owner,id,List.of()).status()).isEqualTo(INVALID_INPUT);
    }
    @Test void changedStoredMetadataOrOriginalMakesPreparedSnapshotStale() throws Exception {
        grant(PHOTO_PIXELS); var ready=prepare(candidate(VerificationQuestionType.PHOTO_DIRECT));
        originals.put(key,png(3,3)); assertThat(adapter.revalidate(owner,ready.prepared()).status()).isEqualTo(EVIDENCE_STALE);
    }
    @Test void forgedPreparedBodyIsRebuiltRatherThanForwarded() {
        grant(PHOTO_PIXELS);var ready=prepare(candidate(VerificationQuestionType.PHOTO_DIRECT)).prepared();
        var evil=new QuestionVerificationRequest(ready.request().candidateId(),ready.request().questionType(),"forged",ready.request().options(),ready.request().evidence());
        var replaced=new PreparedEvidence(evil,ready.consentId(),ready.consentVersion(),ready.snapshotHash(),ready.selection(),ready.traces(),ready.deterministicCheck());
        var result=adapter.revalidate(owner,replaced);assertThat(result.status()).isEqualTo(READY);
        assertThat(result.prepared().request().question()).isNotEqualTo("forged");
    }
    @Test void legacyInferredAndPostGenerationDataAreNotUserConfirmation() {
        grant(USER_CONFIRMED_INFO);assertThat(prepare(candidate(VerificationQuestionType.RECALL_GUIDED)).status()).isEqualTo(INSUFFICIENT_EVIDENCE);verifyNoInteractions(storage);
    }
    @Test void separatePreGenerationConfirmationHasAppendOnlyRevisionsAndCanWithdraw() {
        grant(USER_CONFIRMED_INFO);var id=candidate(VerificationQuestionType.RECALL_GUIDED);
        var c=confirmations.confirm(owner,albumId,photoId,new ConfirmationInput(0,LocalDate.of(2026,1,2),"부산",List.of("직접 케이크를 먹었다"),true));
        var ready=prepare(id);assertThat(ready.status()).isEqualTo(READY);
        assertThat(ready.prepared().request().evidence().get(0).value()).contains("직접 케이크를 먹었다").doesNotContain("LEGACY_CONFIRMATION");
        assertThatThrownBy(() -> confirmations.confirm(owner,albumId,photoId,new ConfirmationInput(0,null,null,List.of("다른 내용"),true))).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
        confirmations.withdraw(owner,albumId,photoId,c.revision());assertThat(prepare(id).status()).isEqualTo(INSUFFICIENT_EVIDENCE);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM verification_photo_confirmations WHERE photo_id=?",Integer.class,photoId)).isEqualTo(2);verifyNoInteractions(storage);
    }
    @Test void modifiedConfirmationHashOrForeignConfirmingUserIsNotTrusted() {
        grant(USER_CONFIRMED_INFO);var id=candidate(VerificationQuestionType.RECALL_GUIDED);
        confirmations.confirm(owner,albumId,photoId,new ConfirmationInput(0,null,null,List.of("직접 확인한 사실"),true));
        db.update("UPDATE verification_photo_confirmations SET facts_json='[\"fabricated\"]' WHERE photo_id=?",photoId);
        assertThat(prepare(id).status()).isEqualTo(EVIDENCE_STALE);
        db.update("UPDATE verification_photo_confirmations SET user_id=? WHERE photo_id=?",other,photoId);
        assertThat(prepare(id).status()).isEqualTo(INSUFFICIENT_EVIDENCE);
    }
    @Test void legacyLocationIsNotInventedAsKakaoProvenance() {
        grant(KAKAO_REGION);db.update("UPDATE photos SET metadata_location='부산광역시' WHERE id=?",photoId);
        assertThat(prepare(candidate(VerificationQuestionType.METADATA)).status()).isEqualTo(METADATA_UNTRUSTED);
    }
    @Test void sourceHashMismatchPreventsForgedKakaoEvidence() {
        grant(KAKAO_REGION);db.update("UPDATE photos SET metadata_location='부산광역시' WHERE id=?",photoId);
        evidence.insertMetadata(new VerificationEvidenceRepository.MetadataSource(photoId,"0".repeat(64),"KAKAO_REGION",VerificationHash.sha256("부산광역시"),"REGION_1DEPTH",VerificationPhotoMetadataRecorder.VERSION));
        assertThat(prepare(candidate(VerificationQuestionType.METADATA)).status()).isEqualTo(METADATA_UNTRUSTED);
    }
    @Test void realUploadExtractionCapturesMockKakaoProvenanceAndMetadataAdapterUsesIt() throws Exception {
        byte[] original=jpegExif(6,"2026:01:02 03:04:05",true);
        var builder=RestClient.builder();var mockServer=MockRestServiceServer.bindTo(builder).build();
        var extractor=new PhotoMetadataService(builder);ReflectionTestUtils.setField(extractor,"kakaoRestApiKey","mock-kakao-key");
        mockServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://dapi.kakao.com/v2/local/geo/coord2regioncode.json")))
                .andRespond(withSuccess("{\"documents\":[{\"region_1depth_name\":\"부산광역시\"}]}",MediaType.APPLICATION_JSON));
        String newKey="captured-"+UUID.randomUUID();originals.put(newKey,original);
        when(storage.store(any(),eq(owner),eq(albumId),eq(".jpg"))).thenReturn(newKey);
        var uploader=new PhotoUploadService(albums,photos,new ImageValidationService(),extractor,storage,recorder);
        long added=new TransactionTemplate(transactions).execute(t -> uploader.upload(owner,albumId,List.of(new MockMultipartFile("file","fixture.jpg","image/jpeg",original))).get(0));
        mockServer.verify();grant(KAKAO_REGION);
        String id=candidate(VerificationQuestionType.METADATA,"사진의 카카오 광역 지역은 어디인가요?",List.of("서울특별시","부산광역시","대전광역시","대구광역시"));
        var result=adapter.prepare(owner,id,List.of(new PhotoSelection(added,null,null)));assertThat(result.status()).isEqualTo(READY);
        var e=result.prepared().request().evidence().get(0);assertThat(e.source()).isEqualTo(QuestionVerificationRequest.Source.KAKAO_DERIVED);
        assertThat(e.value()).contains("REGION_1DEPTH").doesNotContain("37.5","127.0");
        assertThat(result.prepared().deterministicCheck().supportedOptionIndices()).containsExactly(1);
        assertThat(evidence.metadata(added).orElseThrow().originalHash()).isEqualTo(VerificationHash.sha256(original));
        // EXIF wall-clock source is captured independently of the legacy timezone conversion.
        grant(EXIF_DATETIME);String dateId=candidate(VerificationQuestionType.METADATA,"사진의 EXIF 촬영 날짜는 언제인가요?",List.of("2026-01-01","2026-01-02","2026-01-03","2026-01-04"));
        var dateResult=adapter.prepare(owner,dateId,List.of(new PhotoSelection(added,null,null)));
        assertThat(dateResult.status()).isEqualTo(READY);assertThat(dateResult.prepared().deterministicCheck().supportedOptionIndices()).containsExactly(1);
    }
    @Test void dateEvidenceRequiresTheActualExifAndDeclaredPrecision() throws Exception {
        byte[] original=jpegExif(1,"2026:01:02 03:04:05",false);String dateKey="date-"+UUID.randomUUID();originals.put(dateKey,original);
        long added=new TransactionTemplate(transactions).execute(t -> {
            var p=new Photo(users.findById(owner).orElseThrow(),albums.findById(albumId).orElseThrow(),dateKey,"date.jpg","image/jpeg",original.length);
            p.updateMetadate(LocalDateTime.of(2026,1,2,3,4,5),null);return photos.saveAndFlush(p).getId();
        });
        grant(EXIF_DATETIME);String id=candidate(VerificationQuestionType.METADATA,"사진의 EXIF 촬영 날짜는 언제인가요?",List.of("2026-01-01","2026-01-02","2026-01-03","2026-01-04"));
        var result=adapter.prepare(owner,id,List.of(new PhotoSelection(added,null,null)));assertThat(result.status()).isEqualTo(READY);
        assertThat(result.prepared().request().evidence().get(0).value()).contains("LOCAL_SECOND","UNKNOWN");
        assertThat(result.prepared().request().evidence().get(0).image()).isNull();assertThat(result.prepared().deterministicCheck().supportedOptionIndices()).containsExactly(1);
        db.update("UPDATE photos SET metadata_taken_at='2025-01-01 00:00:00' WHERE id=?",added);
        assertThat(adapter.prepare(owner,id,List.of(new PhotoSelection(added,null,null))).status()).isEqualTo(METADATA_UNTRUSTED);
    }
    @Test void imageStorageAndDecodeErrorsHaveTechnicalStatusesNotFail() throws Exception {
        grant(PHOTO_PIXELS);var id=candidate(VerificationQuestionType.PHOTO_DIRECT);
        when(storage.loadBounded(eq(key),anyInt())).thenThrow(new java.io.IOException("fixture failure"));assertThat(prepare(id).status()).isEqualTo(IMAGE_READ_FAILED);
        when(storage.loadBounded(eq(key),anyInt())).thenReturn(new byte[]{1,2,3});assertThat(prepare(id).status()).isEqualTo(IMAGE_INVALID);
        when(storage.loadBounded(eq(key),anyInt())).thenThrow(new FileStorageService.StoredFileTooLargeException());assertThat(prepare(id).status()).isEqualTo(IMAGE_TOO_LARGE);
    }
    @Test void consentAndConfirmationApisEnforceJwtOwnershipAndExplicitOptIn() throws Exception {
        mvc.perform(get(path("/verification-consent"))).andExpect(status().isUnauthorized());
        mvc.perform(get(path("/verification-consent")).with(jwt().jwt(j->j.subject(Long.toString(other))))).andExpect(status().isNotFound());
        var policy=consents.get(owner,albumId);String input=mapper.writeValueAsString(new ConsentGrant(policy.version(),policy.noticeHash(),Set.of(QUESTION_AND_OPTIONS,PHOTO_PIXELS),true));
        mvc.perform(post(path("/verification-consent")).with(jwt().jwt(j->j.subject(Long.toString(owner)))).contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true)).andExpect(jsonPath("$.provider").value("OPENAI"));
        var c=consents.get(owner,albumId).consent();
        mvc.perform(get(path("/verification-consent")).with(jwt().jwt(j->j.subject(Long.toString(owner)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.consent.active").value(true));
        mvc.perform(get(path("/photos/"+photoId+"/verification-confirmation")).with(jwt().jwt(j->j.subject(Long.toString(owner)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.registered").value(false));
        mvc.perform(delete(path("/verification-consent/"+c.id())).with(jwt().jwt(j->j.subject(Long.toString(other))))).andExpect(status().isNotFound());
        mvc.perform(delete(path("/verification-consent/"+c.id())).with(jwt().jwt(j->j.subject(Long.toString(owner))))).andExpect(status().isNoContent());
        String confirm="{\"expectedRevision\":0,\"facts\":[\"직접 확인한 사실\"],\"confirmed\":true}";
        mvc.perform(put(path("/photos/"+photoId+"/verification-confirmation")).with(jwt().jwt(j->j.subject(Long.toString(other)))).contentType(MediaType.APPLICATION_JSON).content(confirm)).andExpect(status().isNotFound());
        mvc.perform(put(path("/photos/"+photoId+"/verification-confirmation")).with(jwt().jwt(j->j.subject(Long.toString(owner)))).contentType(MediaType.APPLICATION_JSON).content(confirm)).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(delete(path("/photos/"+photoId+"/verification-confirmation?expectedRevision=1")).with(jwt().jwt(j->j.subject(Long.toString(owner))))).andExpect(status().isOk()).andExpect(jsonPath("$.withdrawn").value(true));
    }
    @Test void wrongVersionHashOrAcceptanceCannotGrantConsent() {
        var policy=consents.get(owner,albumId);
        for(var grant:List.of(new ConsentGrant("wrong",policy.noticeHash(),Set.of(QUESTION_AND_OPTIONS,PHOTO_PIXELS),true),
                new ConsentGrant(policy.version(),"wrong",Set.of(QUESTION_AND_OPTIONS,PHOTO_PIXELS),true),
                new ConsentGrant(policy.version(),policy.noticeHash(),Set.of(QUESTION_AND_OPTIONS,PHOTO_PIXELS),false)))
            assertThatThrownBy(()->consents.grant(owner,albumId,grant)).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
        assertThat(consents.get(owner,albumId).consent()).isNull();
    }
    @Test void credentialsAndProtectedUrlsCannotBecomeConfirmedFacts() {
        for(String fact:List.of("Bearer mock-private-token","https://protected.example.test/photo", "api_key=mock-secret"))
            assertThatThrownBy(()->confirmations.confirm(owner,albumId,photoId,new ConfirmationInput(0,null,null,List.of(fact),true))).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
    }
}
