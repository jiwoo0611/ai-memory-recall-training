package com.konkuk.memory.service;

import com.konkuk.memory.dto.verification.QuestionVerificationRequest;
import java.util.function.Supplier;

/** Thread-confined, one-use authorization; never exposed by an HTTP endpoint or Spring bean. */
final class VerificationSendAuthorization {
    private record Permit(QuestionVerificationRequest request, Supplier<Boolean> current) {}
    private static final ThreadLocal<Permit> ACTIVE = new ThreadLocal<>();
    static <T> T with(QuestionVerificationRequest request, Supplier<Boolean> current, Supplier<T> call) {
        if (ACTIVE.get() != null) throw new IllegalStateException("Nested verification dispatch");
        ACTIVE.set(new Permit(request, current));
        try { return call.get(); } finally { ACTIVE.remove(); }
    }
    static boolean consume(QuestionVerificationRequest request) {
        var permit = ACTIVE.get(); ACTIVE.remove();
        return permit != null && permit.request() == request && Boolean.TRUE.equals(permit.current().get());
    }
}
