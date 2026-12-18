package com.supportos.tools.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.web.ApiException;
import com.supportos.tools.web.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Runs inside the audit aspect (higher order number = inner), so replays are audited too.
 * Errors are not cached: the key is released so the client can fix the request and retry.
 */
@Aspect
@Component
@Order(2)
public class IdempotencyAspect {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";
    private static final Logger log = LoggerFactory.getLogger(IdempotencyAspect.class);

    private final IdempotencyStore store;
    private final ObjectMapper mapper;

    public IdempotencyAspect(IdempotencyStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    @Around("@annotation(com.supportos.tools.idempotency.Idempotent)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        HttpServletRequest request = RequestContext.current();
        String key = request.getHeader(HEADER);
        if (key == null || key.isBlank() || key.length() > 100) {
            throw new ApiException(400, "IDEMPOTENCY_KEY_REQUIRED",
                    "Send a unique Idempotency-Key header (max 100 characters) with this request");
        }
        AuthenticatedUser user = RequestContext.user();
        // Keys are scoped per user and endpoint, so two callers cannot collide on one key.
        String redisKey = "idem:" + user.userId() + ":" + request.getMethod() + ":" + request.getRequestURI()
                + ":" + key;
        String hash = sha256(mapper.writeValueAsString(RequestContext.bodyArguments(pjp)));

        boolean claimed;
        try {
            claimed = store.tryClaim(redisKey, hash);
        } catch (DataAccessException redisDown) {
            // Fail open: the database unique key on (actor, idempotency key) still blocks duplicates.
            log.warn("Idempotency store unavailable, relying on database constraint: {}", redisDown.getMessage());
            return pjp.proceed();
        }

        if (!claimed) {
            return replayOrReject(redisKey, hash);
        }
        try {
            Object result = pjp.proceed();
            if (result instanceof ResponseEntity<?> response && response.getStatusCode().is2xxSuccessful()) {
                store.complete(redisKey, hash, response.getStatusCode().value(),
                        mapper.writeValueAsString(response.getBody()));
            } else {
                store.release(redisKey);
            }
            return result;
        } catch (Throwable t) {
            store.release(redisKey);
            throw t;
        }
    }

    private Object replayOrReject(String redisKey, String hash) throws JsonProcessingException {
        IdempotencyStore.Entry entry = store.find(redisKey)
                .orElseThrow(() -> ApiException.conflict("IDEMPOTENCY_IN_PROGRESS",
                        "A request with this Idempotency-Key is being processed"));
        if (!entry.requestHash().equals(hash)) {
            throw new ApiException(422, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request body");
        }
        if (entry.state() == IdempotencyStore.State.IN_PROGRESS) {
            throw ApiException.conflict("IDEMPOTENCY_IN_PROGRESS",
                    "A request with this Idempotency-Key is being processed");
        }
        return ResponseEntity.status(entry.status())
                .header(REPLAYED_HEADER, "true")
                .body(mapper.readTree(entry.body()));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
