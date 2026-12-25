package com.supportos.ticket.sla;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Bug round 8 (resilience): when Redis was down for more than about 3 seconds, the SLA consumer
 * used up its 3 retries and parked the event on the dead-letter topic, which nothing reads. Every
 * ticket opened during the outage silently had no SLA timers. Connection failures now keep
 * retrying with backoff, so the timers are set once Redis is back.
 */
@SpringBootTest(properties = {
        "supportos.jwt.secret=" + IntegrationTestBase.SECRET,
        "supportos.sla.consumer-group=sla-outage-test",
        "supportos.sla.key-prefix=outage:sla:due:",
        "supportos.kafka.retry.initial-interval=200ms",
        "supportos.kafka.retry.max-interval=1s",
        "supportos.kafka.retry.max-elapsed=2m"})
class SlaRedisOutageIntegrationTest extends IntegrationTestBase {

    @Autowired TicketService tickets;
    @MockitoSpyBean SlaTimerStore timers;

    @Test
    void ticketOpenedWhileRedisIsDownGetsItsTimersWhenRedisIsBack() throws Exception {
        AtomicBoolean redisDown = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (redisDown.get()) {
                throw new RedisConnectionFailureException("Unable to connect to Redis");
            }
            return inv.callRealMethod();
        }).when(timers).schedule(any(), any(), any());

        AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), "outage@test.local", Role.CUSTOMER);
        UUID ticketId = tickets.create(customer, new CreateTicketRequest("Outage", "Where is my order?", null))
                .ticket().id();

        Thread.sleep(6000); // longer than the old 3 retries a second apart
        redisDown.set(false);

        await().atMost(Duration.ofSeconds(30))
                .until(() -> timers.dueAt(SlaKind.RESOLUTION, ticketId).isPresent());
    }
}
