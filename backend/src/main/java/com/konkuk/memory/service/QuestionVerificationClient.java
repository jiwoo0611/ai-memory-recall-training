package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.QuestionVerificationClientResult;
import com.konkuk.memory.dto.verification.QuestionVerificationRequest;

public interface QuestionVerificationClient {
    QuestionVerificationClientResult verify(QuestionVerificationRequest request);
}
