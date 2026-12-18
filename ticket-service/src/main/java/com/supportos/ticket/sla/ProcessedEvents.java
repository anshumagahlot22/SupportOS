package com.supportos.ticket.sla;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Component
public class ProcessedEvents {

    private final JdbcTemplate jdbc;

    public ProcessedEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True the first time this consumer sees the event; false for a redelivery. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markFirstSeen(UUID eventId, String consumer) {
        return jdbc.update("""
                INSERT INTO processed_events (event_id, consumer, processed_at) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """, eventId, consumer, Timestamp.from(Instant.now())) == 1;
    }
}
