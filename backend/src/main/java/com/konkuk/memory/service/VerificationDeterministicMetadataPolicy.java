package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.DeterministicCheck;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.util.*;

/** Exact supported templates only. Never guesses natural-language claims or the generator's key. */
@Service
public class VerificationDeterministicMetadataPolicy {
    public DeterministicCheck assess(String question, List<String> options, Map<String, String> values) {
        String field = switch (question) {
            case "사진의 EXIF 촬영 날짜는 언제인가요?" -> "EXIF_DATE";
            case "사진의 카카오 광역 지역은 어디인가요?" -> "KAKAO_REGION";
            case "사용자가 확인한 촬영 날짜는 언제인가요?" -> "CONFIRMED_DATE";
            default -> null;
        };
        if (field == null) return new DeterministicCheck("NOT_APPLICABLE", null, List.of());
        String value = values.get(field);
        if (value == null) return new DeterministicCheck("INSUFFICIENT_EVIDENCE", field, List.of());
        if (field.endsWith("DATE")) {
            try { for (String option : options) if (!LocalDate.parse(option).toString().equals(option)) throw new IllegalArgumentException(); }
            catch (RuntimeException e) { return new DeterministicCheck("AMBIGUOUS_OPTIONS", field, List.of()); }
        } else {
            // Exact lexical region codes/names only; no synonym/geographic-hierarchy inference.
            Set<String> administrativeNames = Set.of("서울특별시", "부산광역시", "대구광역시", "인천광역시", "광주광역시", "대전광역시", "울산광역시", "세종특별자치시",
                    "경기도", "강원특별자치도", "충청북도", "충청남도", "전북특별자치도", "전라남도", "경상북도", "경상남도", "제주특별자치도");
            if (!administrativeNames.contains(value) || !administrativeNames.containsAll(options)) return new DeterministicCheck("AMBIGUOUS_OPTIONS", field, List.of());
        }
        List<Integer> matches = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) if (value.equals(options.get(i))) matches.add(i);
        return new DeterministicCheck(matches.size() == 1 ? "UNIQUE_MATCH" : "NO_UNIQUE_MATCH", field, List.copyOf(matches));
    }
}
