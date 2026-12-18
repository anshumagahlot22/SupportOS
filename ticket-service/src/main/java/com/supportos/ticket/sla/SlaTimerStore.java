package com.supportos.ticket.sla;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Pending SLA deadlines as Redis sorted sets: member = ticket id, score = due time (epoch ms).
 * "What is due now" is one ZRANGEBYSCORE instead of a table scan, and ZADD/ZREM are
 * idempotent, so replays do no harm.
 */
@Component
public class SlaTimerStore {

    private final StringRedisTemplate redis;
    private final String keyPrefix;

    public SlaTimerStore(StringRedisTemplate redis, SlaProperties props) {
        this.redis = redis;
        this.keyPrefix = props.keyPrefix();
    }

    private String key(SlaKind kind) {
        return keyPrefix + kind.name().toLowerCase();
    }

    public void schedule(SlaKind kind, UUID ticketId, Instant dueAt) {
        redis.opsForZSet().add(key(kind), ticketId.toString(), dueAt.toEpochMilli());
    }

    public void cancel(SlaKind kind, UUID ticketId) {
        redis.opsForZSet().remove(key(kind), ticketId.toString());
    }

    public Optional<Instant> dueAt(SlaKind kind, UUID ticketId) {
        Double score = redis.opsForZSet().score(key(kind), ticketId.toString());
        return Optional.ofNullable(score).map(s -> Instant.ofEpochMilli(s.longValue()));
    }

    /**
     * Returns timers that are due and removes them. ZREM returns 1 only for the instance that
     * actually removed the member, so with several instances each timer is claimed once.
     */
    public List<DueTimer> claimDue(SlaKind kind, Instant now, int limit) {
        Set<TypedTuple<String>> due = redis.opsForZSet()
                .rangeByScoreWithScores(key(kind), 0, now.toEpochMilli(), 0, limit);
        List<DueTimer> claimed = new ArrayList<>();
        if (due == null) {
            return claimed;
        }
        for (TypedTuple<String> t : due) {
            Long removed = redis.opsForZSet().remove(key(kind), t.getValue());
            if (removed != null && removed == 1L && t.getScore() != null) {
                claimed.add(new DueTimer(kind, UUID.fromString(t.getValue()),
                        Instant.ofEpochMilli(t.getScore().longValue())));
            }
        }
        return claimed;
    }

    public record DueTimer(SlaKind kind, UUID ticketId, Instant dueAt) {
    }
}
