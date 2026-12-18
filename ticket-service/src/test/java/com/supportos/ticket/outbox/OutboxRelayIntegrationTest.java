package com.supportos.ticket.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.events.TicketEvent;
import com.supportos.common.events.TicketEventType;
import com.supportos.common.events.Topics;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "supportos.jwt.secret=" + IntegrationTestBase.SECRET)
@AutoConfigureMockMvc
class OutboxRelayIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired OutboxRepository outbox;

    @Test
    void ticketCreationIsPublishedToKafkaKeyedByTicketId() throws Exception {
        var customer = new AuthenticatedUser(UUID.randomUUID(), "c@test.local", Role.CUSTOMER);
        String body = mvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(customer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Refund\",\"message\":\"Where is my refund?\",\"priority\":\"HIGH\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String ticketId = mapper.readTree(body).at("/ticket/id").asText();

        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            consumer.subscribe(List.of(Topics.TICKET_EVENTS));
            List<ConsumerRecord<String, String>> mine = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (ticketId.equals(r.key())) {
                        mine.add(r);
                    }
                });
                assertThat(mine).isNotEmpty();
            });

            TicketEvent event = mapper.readValue(mine.getFirst().value(), TicketEvent.class);
            assertThat(event.type()).isEqualTo(TicketEventType.TICKET_CREATED);
            assertThat(event.ticketId()).hasToString(ticketId);
            assertThat(event.priority()).isEqualTo("HIGH");
            assertThat(event.eventId()).isNotNull();
        }
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outbox.findById(
                        outbox.findAll().stream()
                                .filter(e -> e.getAggregateId().toString().equals(ticketId))
                                .findFirst().orElseThrow().getId()).orElseThrow().getPublishedAt()).isNotNull());
    }
}
