package com.supportos.ticket.sla;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.events.Topics;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import com.supportos.ticket.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Short SLA targets so breaches happen within the test. Own consumer group and Redis keys,
 * because other cached test contexts (with the normal targets) share the same Kafka and Redis.
 */
@SpringBootTest(properties = {
        "supportos.jwt.secret=" + IntegrationTestBase.SECRET,
        "supportos.sla.consumer-group=sla-timer-test",
        "supportos.sla.key-prefix=test:sla:due:",
        "supportos.sla.first-response.MEDIUM=3s",
        "supportos.sla.resolution.MEDIUM=1h",
        "supportos.sla.scan-interval=300ms"})
@AutoConfigureMockMvc
class SlaTimerIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired SlaTimerStore timers;
    @Autowired SlaBreachRepository breaches;
    @Autowired OutboxRepository outbox;
    @Autowired KafkaTemplate<String, String> kafka;

    private final AuthenticatedUser customer = user(Role.CUSTOMER);
    private final AuthenticatedUser agent = user(Role.AGENT);

    @Test
    void unansweredTicketBreachesFirstResponseSla() throws Exception {
        UUID ticketId = openTicket();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.FIRST_RESPONSE, ticketId).isPresent());

        await().atMost(Duration.ofSeconds(15))
                .until(() -> !breaches.findByTicketIdOrderByBreachedAt(ticketId).isEmpty());

        assertThat(breaches.findByTicketIdOrderByBreachedAt(ticketId))
                .extracting(SlaBreach::getKind).containsExactly(SlaKind.FIRST_RESPONSE);
        assertThat(outbox.findAll()).anyMatch(e -> e.getAggregateId().equals(ticketId)
                && e.getEventType().equals("SLA_BREACHED"));
        mvc.perform(get("/api/tickets/{id}/sla", ticketId).header("Authorization", bearer(agent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstResponseDueAt").doesNotExist())
                .andExpect(jsonPath("$.resolutionDueAt").exists())
                .andExpect(jsonPath("$.breaches[0].kind").value("FIRST_RESPONSE"));
    }

    @Test
    void agentReplyInTimeStopsFirstResponseTimer() throws Exception {
        UUID ticketId = openTicket();
        String conversationId = conversationOf(ticketId);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.FIRST_RESPONSE, ticketId).isPresent());

        mvc.perform(post("/api/conversations/{id}/messages", conversationId)
                        .header("Authorization", bearer(agent))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"On it\"}"))
                .andExpect(status().isCreated());

        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.FIRST_RESPONSE, ticketId).isEmpty());
        Thread.sleep(4000); // past the 3s target
        assertThat(breaches.findByTicketIdOrderByBreachedAt(ticketId)).isEmpty();
        assertThat(timers.dueAt(SlaKind.RESOLUTION, ticketId)).isPresent();
    }

    @Test
    void replayedCreatedEventDoesNotRestartTimersOfResolvedTicket() throws Exception {
        UUID ticketId = openTicket();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.RESOLUTION, ticketId).isPresent());

        mvc.perform(patch("/api/tickets/{id}/status", ticketId)
                        .header("Authorization", bearer(agent))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.RESOLUTION, ticketId).isEmpty());

        // Simulate Kafka redelivering the original TICKET_CREATED event.
        String created = outbox.findAll().stream()
                .filter(e -> e.getAggregateId().equals(ticketId) && e.getEventType().equals("TICKET_CREATED"))
                .findFirst().orElseThrow().getPayload();
        kafka.send(Topics.TICKET_EVENTS, ticketId.toString(), created).get();

        Thread.sleep(3000);
        assertThat(timers.dueAt(SlaKind.RESOLUTION, ticketId)).isEmpty();
        assertThat(timers.dueAt(SlaKind.FIRST_RESPONSE, ticketId)).isEmpty();
    }

    /**
     * Bug round 4 (ticket lifecycle and SLA): resolving cancels both timers, but reopening a
     * resolved ticket started none, so a reopened ticket could never breach its SLA.
     */
    @Test
    void reopenedTicketGetsANewResolutionTimer() throws Exception {
        UUID ticketId = openTicket();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.RESOLUTION, ticketId).isPresent());

        changeStatus(ticketId, "RESOLVED");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.RESOLUTION, ticketId).isEmpty());

        Instant reopenedAt = Instant.now();
        changeStatus(ticketId, "WAITING_ON_AGENT");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> timers.dueAt(SlaKind.RESOLUTION, ticketId).isPresent());
        assertThat(timers.dueAt(SlaKind.RESOLUTION, ticketId).orElseThrow())
                .isAfterOrEqualTo(reopenedAt.plus(Duration.ofMinutes(59)));
        assertThat(timers.dueAt(SlaKind.FIRST_RESPONSE, ticketId)).isEmpty();
    }

    private void changeStatus(UUID ticketId, String next) throws Exception {
        mvc.perform(patch("/api/tickets/{id}/status", ticketId).header("Authorization", bearer(agent))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + next + "\"}"))
                .andExpect(status().isOk());
    }

    private UUID openTicket() throws Exception {
        String body = mvc.perform(post("/api/tickets")
                        .header("Authorization", bearer(customer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Help\",\"message\":\"Package missing\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(mapper.readTree(body).at("/ticket/id").asText());
    }

    private String conversationOf(UUID ticketId) throws Exception {
        String body = mvc.perform(get("/api/tickets/{id}/conversations", ticketId)
                        .header("Authorization", bearer(customer)))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get(0).get("id").asText();
    }

    private String bearer(AuthenticatedUser user) {
        return "Bearer " + jwt.issueAccessToken(user);
    }

    private static AuthenticatedUser user(Role role) {
        return new AuthenticatedUser(UUID.randomUUID(), role.name().toLowerCase() + "@test.local", role);
    }
}
