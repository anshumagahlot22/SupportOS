package com.supportos.tools.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.tools.config.ToolsProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/** Redis record per idempotency key: IN_PROGRESS while running, then the stored response. */
@Component
public class IdempotencyStore {

    /** Lease for a running request, so a crashed instance does not block the key forever. */
    private static final Duration IN_PROGRESS_LEASE = Duration.ofSeconds(60);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final Duration ttl;

    public IdempotencyStore(StringRedisTemplate redis, ObjectMapper mapper, ToolsProperties props) {
        this.redis = redis;
        this.mapper = mapper;
        this.ttl = props.idempotencyTtl();
    }

    /** SET NX: only one request per key gets true. */
    public boolean tryClaim(String key, String requestHash) {
        Boolean ok = redis.opsForValue().setIfAbsent(key, write(Entry.inProgress(requestHash)), IN_PROGRESS_LEASE);
        return Boolean.TRUE.equals(ok);
    }

    public Optional<Entry> find(String key) {
        String raw = redis.opsForValue().get(key);
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(mapper.readValue(raw, Entry.class));
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    public void complete(String key, String requestHash, int status, String body) {
        redis.opsForValue().set(key, write(new Entry(State.DONE, requestHash, status, body)), ttl);
    }

    public void release(String key) {
        redis.delete(key);
    }

    private String write(Entry entry) {
        try {
            return mapper.writeValueAsString(entry);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public enum State { IN_PROGRESS, DONE }

    public record Entry(State state, String requestHash, int status, String body) {
        static Entry inProgress(String hash) {
            return new Entry(State.IN_PROGRESS, hash, 0, null);
        }
    }
}
