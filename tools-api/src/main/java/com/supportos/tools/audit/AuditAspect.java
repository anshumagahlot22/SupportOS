package com.supportos.tools.audit;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.web.ApiException;
import com.supportos.tools.idempotency.IdempotencyAspect;
import com.supportos.tools.web.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.time.Clock;

/** Outermost aspect: sees successes, failures and idempotent replays. */
@Aspect
@Component
@Order(1)
public class AuditAspect {

    private final AuditWriter writer;
    private final ArgumentMasker masker;
    private final Clock clock = Clock.systemUTC();

    public AuditAspect(AuditWriter writer, ArgumentMasker masker) {
        this.writer = writer;
        this.masker = masker;
    }

    @Around("@annotation(audited)")
    public Object around(ProceedingJoinPoint pjp, Audited audited) throws Throwable {
        long start = System.nanoTime();
        HttpServletRequest request = RequestContext.current();
        String outcome = "SUCCESS";
        String error = null;
        try {
            Object result = pjp.proceed();
            if (result instanceof ResponseEntity<?> r && r.getHeaders().containsKey(IdempotencyAspect.REPLAYED_HEADER)) {
                outcome = "REPLAYED";
            }
            return result;
        } catch (ApiException e) {
            outcome = "FAILURE";
            error = e.code();
            throw e;
        } catch (Throwable t) {
            outcome = "FAILURE";
            error = t.getClass().getSimpleName();
            throw t;
        } finally {
            AuthenticatedUser actor = RequestContext.userOrNull();
            writer.write(new AuditLogEntry(
                    clock.instant(),
                    actor == null ? null : actor.userId(),
                    actor == null ? null : actor.role().name(),
                    audited.value(),
                    request.getMethod() + " " + request.getRequestURI(),
                    masker.mask(RequestContext.pathVariables(), RequestContext.bodyArguments(pjp)),
                    outcome,
                    error,
                    (System.nanoTime() - start) / 1_000_000,
                    request.getHeader("X-Correlation-Id"),
                    request.getHeader(IdempotencyAspect.HEADER)));
        }
    }
}
