package com.supportos.ticket.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.events.TicketEvent;
import com.supportos.common.events.TicketEventType;
import com.supportos.common.events.Topics;
import com.supportos.ticket.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Bug round 3 (Kafka flows): with two ticket-service instances, SKIP LOCKED let the second relay
 * pick up a ticket's later events while the first was still sending the earlier ones, so
 * consumers could see "resolved" before "created". Only one relay may publish at a time.
 */
@SpringBootTest(properties = "supportos.jwt.secret=" + IntegrationTestBase.SECRET)
class OutboxOrderingIntegrationTest extends IntegrationTestBase {

    @Autowired OutboxRepository outbox;
    @Autowired OutboxRelay relay;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired ObjectMapper mapper;

    @Test
    void aSecondRelayWaitsWhileAnotherIsPublishing() throws Exception {
        UUID ticket = UUID.randomUUID();
        Instant t0 = Instant.now();
        OutboxEvent first = outbox.save(event(ticket, TicketEventType.MESSAGE_POSTED, t0));
        OutboxEvent second = outbox.save(event(ticket, TicketEventType.STATUS_CHANGED, t0.plusMillis(5)));

        // Instance A: has taken the relay lock and the first event, and is slow to send it
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread instanceA = new Thread(() -> tx.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, OutboxRelay.RELAY_LOCK_KEY);
            jdbc.queryForList("SELECT id FROM outbox_events WHERE id = ? FOR UPDATE", first.getId());
            holding.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            status.setRollbackOnly();
        }));
        instanceA.start();
        assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

        relay.publishPending();     // instance B, called directly
        Thread.sleep(1500);         // and the scheduled relay gets a few turns too
        assertThat(outbox.findById(second.getId()).orElseThrow().getPublishedAt())
                .as("a later event of the ticket must not go out before the earlier one").isNull();

        release.countDown();
        instanceA.join();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            Instant a = outbox.findById(first.getId()).orElseThrow().getPublishedAt();
            Instant b = outbox.findById(second.getId()).orElseThrow().getPublishedAt();
            assertThat(a).isNotNull();
            assertThat(b).isNotNull().isAfterOrEqualTo(a);
        });
    }

    private OutboxEvent event(UUID ticket, TicketEventType type, Instant at) throws Exception {
        TicketEvent e = TicketEvent.of(type, ticket, at).build();
        return new OutboxEvent(UUID.randomUUID(), ticket, type.name(), Topics.TICKET_EVENTS,
                mapper.writeValueAsString(e), at);
    }
}
