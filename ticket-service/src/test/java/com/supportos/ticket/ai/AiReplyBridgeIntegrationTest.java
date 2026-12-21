package com.supportos.ticket.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "supportos.jwt.secret=" + IntegrationTestBase.SECRET,
        "supportos.ai.enabled=true",
        "supportos.ai.connect-retries=0",
        "supportos.ai.event-timeout=3s",
        "resilience4j.circuitbreaker.instances.aiService.sliding-window-size=2",
        "resilience4j.circuitbreaker.instances.aiService.minimum-number-of-calls=2",
        "resilience4j.circuitbreaker.instances.aiService.wait-duration-in-open-state=1h",
        "resilience4j.circuitbreaker.instances.aiService.automatic-transition-from-open-to-half-open-enabled=false"
})
@AutoConfigureMockMvc
class AiReplyBridgeIntegrationTest extends IntegrationTestBase {

    /** Stand-in for ai-service: answers POST /api/ai/agent/stream as the test tells it to. */
    static final HttpServer fakeAi;
    static final AtomicReference<String> mode = new AtomicReference<>("ok");
    static final List<String[]> calls = new CopyOnWriteArrayList<>(); // {authorization, body}

    static {
        try {
            fakeAi = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        fakeAi.createContext("/api/ai/agent/stream", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(new String[]{exchange.getRequestHeaders().getFirst("Authorization"), body});
            if ("fail".equals(mode.get())) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            boolean handover = "handover".equals(mode.get());
            String reply = handover
                    ? "{\"reply\":\"A refund of ₹3,499.00 needs a support agent's approval.\",\"needsHuman\":true,"
                      + "\"escalationReason\":\"OVER_AUTO_LIMIT\",\"pendingApproval\":{\"approvalId\":\"a-1\","
                      + "\"orderNumber\":\"ORD-1001\",\"amount\":\"3499.00\"}}"
                    : "{\"reply\":\"Your order ORD-1002 is shipped.\",\"needsHuman\":false,\"escalationReason\":null}";
            String sse = "event: step\ndata: {\"node\":\"classify\"}\n\n"
                    + "event: step\ndata: {\"node\":\"lookup_order\"}\n\n"
                    + "event: reply\ndata: " + reply + "\n\n"
                    + "event: done\ndata: {}\n\n";
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        fakeAi.start();
    }

    @DynamicPropertySource
    static void aiUrl(DynamicPropertyRegistry registry) {
        registry.add("supportos.ai.base-url", () -> "http://localhost:" + fakeAi.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        fakeAi.stop(0);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JwtService jwtService;

    @Autowired
    CircuitBreakerRegistry breakers;

    private final AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), "c@example.com", Role.CUSTOMER);

    @BeforeEach
    void reset() {
        mode.set("ok");
        calls.clear();
        breakers.circuitBreaker("aiService").reset();
    }

    @Test
    void customerMessageGetsAnAiReplyInTheSameConversation() throws Exception {
        String conversationId = openTicket();
        await().atMost(Duration.ofSeconds(10)).until(() -> messages(conversationId).size() == 2);

        JsonNode ai = messages(conversationId).get(1);
        assertThat(ai.get("senderType").asText()).isEqualTo("AI");
        assertThat(ai.get("content").asText()).isEqualTo("Your order ORD-1002 is shipped.");

        // ai-service was called once, as the customer, with the conversation and message ids
        assertThat(calls).hasSize(1);
        AuthenticatedUser caller = jwtService.parse(calls.getFirst()[0].substring(7));
        assertThat(caller.userId()).isEqualTo(customer.userId());
        assertThat(caller.role()).isEqualTo(Role.CUSTOMER);
        JsonNode body = mapper.readTree(calls.getFirst()[1]);
        assertThat(body.get("conversationId").asText()).isEqualTo(conversationId);
        assertThat(body.get("messageId").asText()).isEqualTo(messages(conversationId).get(0).get("id").asText());
    }

    @Test
    void aiRepliesDoNotTriggerAnotherAiCall() throws Exception {
        String conversationId = openTicket();
        postMessage(conversationId, "Thanks!");
        await().atMost(Duration.ofSeconds(10)).until(() -> messages(conversationId).size() == 4);
        Thread.sleep(300);
        assertThat(calls).hasSize(2); // one per customer message, none for the two AI replies
    }

    @Test
    void handoverReplyIsStillPostedForTheCustomer() throws Exception {
        mode.set("handover");
        String conversationId = openTicket();
        await().atMost(Duration.ofSeconds(10)).until(() -> messages(conversationId).size() == 2);
        assertThat(messages(conversationId).get(1).get("content").asText()).contains("needs a support agent's approval");
    }

    @Test
    void whenTheAiIsDownTheCustomerIsToldAPersonWillReplyAndTheBreakerOpens() throws Exception {
        mode.set("fail");
        String first = openTicket();
        await().atMost(Duration.ofSeconds(10)).until(() -> messages(first).size() == 2);
        JsonNode note = messages(first).get(1);
        assertThat(note.get("senderType").asText()).isEqualTo("SYSTEM");
        assertThat(note.get("content").asText()).isEqualTo(AiReplyBridge.FALLBACK_TEXT);

        String second = openTicket();
        await().atMost(Duration.ofSeconds(10)).until(() -> messages(second).size() == 2);
        assertThat(breakers.circuitBreaker("aiService").getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // circuit open: no call reaches ai-service, but the customer still gets the note at once
        String third = openTicket();
        await().atMost(Duration.ofSeconds(10)).until(() -> messages(third).size() == 2);
        assertThat(calls).hasSize(2);
    }

    private String openTicket() throws Exception {
        String response = mvc.perform(post("/api/tickets").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Order status\",\"message\":\"Where is ORD-1002?\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response).get("conversationId").asText();
    }

    private void postMessage(String conversationId, String text) throws Exception {
        mvc.perform(post("/api/conversations/{id}/messages", conversationId).header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"" + text + "\"}"))
                .andExpect(status().isCreated());
    }

    private JsonNode messages(String conversationId) throws Exception {
        String response = mvc.perform(get("/api/conversations/{id}/messages", conversationId)
                        .header("Authorization", bearer()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(response).get("content");
    }

    private String bearer() {
        return "Bearer " + jwtService.issueAccessToken(customer);
    }
}
