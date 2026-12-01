package com.konkuk.memory.service;

import com.konkuk.memory.entity.Question;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class VerifiedQuestionSelectorTest {
    static GeminiQuestionGenerationClient.GeneratedQuestion question(int i,Question.Difficulty difficulty) {
        return new GeminiQuestionGenerationClient.GeneratedQuestion("대상"+(char)('가'+i)+"의 상황은 무엇인가요?",Question.Type.PHOTO_CLUE,difficulty,
                List.of("대상"+i,"다른"+i,"항목"+i,"보기"+i),0,List.of(1L,2L),List.of(),true,"fixture",80);
    }
    @Test void exactQuotasAndTen() {
        var pool=new ArrayList<VerifiedQuestionSelector.Item>();
        for(int i=0;i<15;i++)pool.add(new VerifiedQuestionSelector.Item("c"+i,question(i,i<7?Question.Difficulty.EASY:i<13?Question.Difficulty.MEDIUM:Question.Difficulty.HARD)));
        var result=VerifiedQuestionSelector.select(pool);assertThat(result).hasSize(10);
        assertThat(VerifiedQuestionSelector.missing(result).values()).containsOnly(0);
    }
    @Test void missingHardNeverFilledByEasy() {
        var pool=new ArrayList<VerifiedQuestionSelector.Item>();
        for(int i=0;i<15;i++)pool.add(new VerifiedQuestionSelector.Item("c"+i,question(i,i<8?Question.Difficulty.EASY:Question.Difficulty.MEDIUM)));
        var result=VerifiedQuestionSelector.select(pool);assertThat(result).hasSize(9);
        assertThat(VerifiedQuestionSelector.missing(result).get(Question.Difficulty.HARD)).isEqualTo(1);
    }
    @Test void duplicatesCannotFillQuota() {
        var q=question(1,Question.Difficulty.EASY);
        assertThat(VerifiedQuestionSelector.select(List.of(new VerifiedQuestionSelector.Item("a",q),new VerifiedQuestionSelector.Item("b",q)))).hasSize(1);
    }
    @Test void technicalRetryAllowlistIsBoundedAndRejectsConfigurationErrors() {
        assertThat(VerifiedQuestionGenerationService.retryable("API_HTTP_429")).isTrue();
        assertThat(VerifiedQuestionGenerationService.retryable("API_HTTP_401")).isFalse();
        assertThat(VerifiedQuestionGenerationService.retryable("CONSENT_REQUIRED")).isFalse();
        assertThat(VerifiedQuestionGenerationService.retryable("INVALID_RESPONSE")).isFalse();
    }
}
