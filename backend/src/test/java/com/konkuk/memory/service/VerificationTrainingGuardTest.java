package com.konkuk.memory.service;
import com.konkuk.memory.config.QuestionVerificationProperties;
import com.konkuk.memory.entity.Question;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class VerificationTrainingGuardTest {
    Question mc(){return new Question(null,1,"fixture",Question.Type.PHOTO_CLUE,"{}",true,"fixture","legacy",Question.Format.MULTIPLE_CHOICE,"[]","{}");}
    @Test void disabledKeepsLegacyMultipleChoiceWithoutEvidenceOrDatabaseAccess() {
        var store=mock(VerificationPipelineStore.class);var evidence=mock(QuestionVerificationEvidenceService.class);var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var guard=new VerificationTrainingGuard(new QuestionVerificationProperties(false,"",""),store,evidence,null,db);
        assertThat(guard.requireRetrain(1,2,List.of(mc()))).isNull();verifyNoInteractions(store,evidence,db);
    }
    @Test void mixedSessionCannotHideUnverifiedMultipleChoiceBehindFreeText() {
        var guard=new VerificationTrainingGuard(new QuestionVerificationProperties(true,"mock","mock"),null,null,null,null);
        var free=new Question(null,2,"fixture",Question.Type.EXPERIENCE,"{}",false,"fixture","legacy");
        assertThatThrownBy(()->guard.requireRetrain(1,2,List.of(mc(),free))).isInstanceOf(com.konkuk.memory.exception.ApiException.class);
    }
}
