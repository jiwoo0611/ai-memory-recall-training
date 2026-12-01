package com.konkuk.memory.service;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class GeminiCandidateBatchTest {
    @Test void acceptsOneCandidateWithoutChangingLegacyMinimum() throws Exception {
        var client=new GeminiQuestionGenerationClient("","mock-model",QuestionVerificationTestFixtures.MAPPER);
        String item="{\"content\":\"이 장면의 대표 활동은 무엇이었나요?\",\"type\":\"PHOTO_CLUE\",\"difficulty\":\"EASY\",\"options\":[\"산책\",\"수영\",\"등산\",\"독서\"],\"correctOptionIndex\":0,\"evidencePhotoIds\":[1],\"displayPhotoIds\":[],\"referenceInformation\":\"공원 산책 장면\"}";
        var batch=client.parseCandidateBatch("{\"questions\":["+item+"]}",Set.of(1L),"{}",4);
        assertThat(batch).hasSize(1);assertThat(batch.get(0).localReason()).isNull();
        assertThatThrownBy(()->client.normalize("{\"questions\":["+item+"]}",Set.of(1L),1,1)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void retainsRejectedAndDuplicateCandidates() throws Exception {
        var client=new GeminiQuestionGenerationClient("","mock-model",QuestionVerificationTestFixtures.MAPPER);
        String item="{\"content\":\"이 장면의 대표 활동은 무엇이었나요?\",\"type\":\"PHOTO_CLUE\",\"difficulty\":\"EASY\",\"options\":[\"산책\",\"수영\",\"등산\",\"독서\"],\"correctOptionIndex\":0,\"evidencePhotoIds\":[1],\"referenceInformation\":\"공원 장면\"}";
        var batch=client.parseCandidateBatch("{\"questions\":["+item+","+item+","+item.replace("PHOTO_CLUE","EXPERIENCE")+"]}",Set.of(1L),"{}",4);
        assertThat(batch).hasSize(3);assertThat(batch.stream().filter(i->i.localReason()!=null)).hasSize(2);
    }
}
