package com.konkuk.memory.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class VerificationDeterministicMetadataPolicyTest {
    final VerificationDeterministicMetadataPolicy policy = new VerificationDeterministicMetadataPolicy();
    @Test void independentlyMatchesDateWithoutGeneratorKey() {
        assertThat(policy.assess("사진의 EXIF 촬영 날짜는 언제인가요?", List.of("2026-01-01","2026-01-02","2026-01-03","2026-01-04"),Map.of("EXIF_DATE","2026-01-02")).supportedOptionIndices()).containsExactly(1);
    }
    @Test void rejectsAmbiguousDateOptions() {
        assertThat(policy.assess("사진의 EXIF 촬영 날짜는 언제인가요?", List.of("어제","오늘","내일","모름"),Map.of("EXIF_DATE","2026-01-02")).status()).isEqualTo("AMBIGUOUS_OPTIONS");
    }
    @Test void independentlyMatchesCoarseRegion() {
        assertThat(policy.assess("사진의 카카오 광역 지역은 어디인가요?", List.of("서울특별시","부산광역시","대전광역시","대구광역시"),Map.of("KAKAO_REGION","부산광역시")).supportedOptionIndices()).containsExactly(1);
    }
    @Test void doesNotInferNaturalLanguageClaimsOrExactAddresses() {
        assertThat(policy.assess("어디에서 식사했나요?",List.of("a","b","c","d"),Map.of()).status()).isEqualTo("NOT_APPLICABLE");
        assertThat(policy.assess("사진의 카카오 광역 지역은 어디인가요?",List.of("부산","부산광역시","a","b"),Map.of("KAKAO_REGION","부산광역시")).status()).isEqualTo("AMBIGUOUS_OPTIONS");
    }
}
