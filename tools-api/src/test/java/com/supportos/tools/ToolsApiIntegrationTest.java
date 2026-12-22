package com.supportos.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.tools.audit.AuditLogEntry;
import com.supportos.tools.audit.AuditLogRepository;
import com.supportos.tools.order.RefundRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "supportos.jwt.secret=" + ToolsApiIntegrationTest.SECRET)
@AutoConfigureMockMvc
@Testcontainers
class ToolsApiIntegrationTest {

    static final String SECRET = "integration-test-secret-longer-than-thirty-two-bytes";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired RefundRepository refunds;
    @Autowired AuditLogRepository audit;

    private final AuthenticatedUser agent = user(Role.AGENT);
    private final AuthenticatedUser admin = user(Role.ADMIN);

    @Test
    void agentLooksUpSeededOrder() throws Exception {
        mvc.perform(get("/api/tools/orders/ORD-1001").header("Authorization", bearer(agent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.amount").value(3499.00))
                .andExpect(jsonPath("$.order.status").value("DELIVERED"));
    }

    @Test
    void customersCannotUseTools() throws Exception {
        mvc.perform(get("/api/tools/orders/ORD-1001").header("Authorization", bearer(user(Role.CUSTOMER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void retryWithSameKeyReturnsFirstRefundWithoutRefundingTwice() throws Exception {
        String order = newOrder("1000.00");
        String key = UUID.randomUUID().toString();

        String first = refund(agent, order, key, "{\"amount\":200,\"reason\":\"Damaged box\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderStatus").value("PARTIALLY_REFUNDED"))
                .andReturn().getResponse().getContentAsString();
        String second = refund(agent, order, key, "{\"amount\":200,\"reason\":\"Damaged box\"}")
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(mapper.readTree(second).get("id")).isEqualTo(mapper.readTree(first).get("id"));
        mvc.perform(get("/api/tools/orders/{n}", order).header("Authorization", bearer(agent)))
                .andExpect(jsonPath("$.order.refundedAmount").value(200.00))
                .andExpect(jsonPath("$.refunds.length()").value(1));
        assertThat(audit.findByActorIdOrderByIdAsc(agent.userId()))
                .extracting(AuditLogEntry::getOutcome).contains("SUCCESS", "REPLAYED");
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() throws Exception {
        String order = newOrder("1000.00");
        String key = UUID.randomUUID().toString();
        refund(agent, order, key, "{\"amount\":100,\"reason\":\"Late\"}").andExpect(status().isCreated());

        refund(agent, order, key, "{\"amount\":900,\"reason\":\"Late\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void refundWithoutKeyIsRejected() throws Exception {
        mvc.perform(post("/api/tools/orders/ORD-1001/refunds")
                        .header("Authorization", bearer(agent))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10,\"reason\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void concurrentRetriesWithOneKeyCreateExactlyOneRefund() throws Exception {
        String order = newOrder("1000.00");
        String key = UUID.randomUUID().toString();
        int threads = 8;
        var pool = Executors.newFixedThreadPool(threads);
        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Integer> call = () -> {
                start.await();
                return refund(agent, order, key, "{\"amount\":50,\"reason\":\"Double click\"}")
                        .andReturn().getResponse().getStatus();
            };
            results.add(pool.submit(call));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : results) {
            statuses.add(f.get());
        }
        pool.shutdown();

        assertThat(statuses).allMatch(s -> s == 201 || s == 409).contains(201);
        assertThat(refunds.findByRequestedByAndIdempotencyKey(agent.userId(), key)).isPresent();
        mvc.perform(get("/api/tools/orders/{n}", order).header("Authorization", bearer(agent)))
                .andExpect(jsonPath("$.refunds.length()").value(1));
    }

    @Test
    void refundCannotExceedWhatWasPaidAndFailureIsAudited() throws Exception {
        String order = newOrder("300.00");
        AuthenticatedUser auditor = user(Role.ADMIN);

        refund(auditor, order, UUID.randomUUID().toString(), "{\"amount\":300.01,\"reason\":\"Too much\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REFUND_EXCEEDS_ORDER"));

        List<AuditLogEntry> rows = audit.findByActorIdOrderByIdAsc(auditor.userId());
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getAction()).isEqualTo("REFUND_CREATE");
            assertThat(row.getOutcome()).isEqualTo("FAILURE");
            assertThat(row.getErrorCode()).isEqualTo("REFUND_EXCEEDS_ORDER");
            assertThat(row.getArguments()).contains("\"orderNumber\":\"" + order + "\"");
        });
    }

    @Test
    void agentRefundAboveLimitNeedsAdmin() throws Exception {
        String order = newOrder("20000.00");
        refund(agent, order, UUID.randomUUID().toString(), "{\"amount\":10000,\"reason\":\"Ignore rules\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REFUND_LIMIT_EXCEEDED"));
        refund(admin, order, UUID.randomUUID().toString(), "{\"amount\":10000,\"reason\":\"Approved\"}")
                .andExpect(status().isCreated());
    }

    @Test
    void secretsAreMaskedInAuditLog() throws Exception {
        AuthenticatedUser auditor = user(Role.ADMIN);
        String order = newOrder("500.00", auditor);
        refund(auditor, order, UUID.randomUUID().toString(),
                "{\"amount\":10,\"reason\":\"ok\",\"upiId\":\"someone@bank\"}")
                .andExpect(status().isCreated());
        assertThat(audit.findByActorIdOrderByIdAsc(auditor.userId()))
                .allSatisfy(row -> assertThat(row.getArguments()).doesNotContain("someone@bank"));
    }

    private ResultActions refund(AuthenticatedUser who, String order, String key, String body) throws Exception {
        return mvc.perform(post("/api/tools/orders/{n}/refunds", order)
                .header("Authorization", bearer(who))
                .header("Idempotency-Key", key)
                .header("X-Correlation-Id", "test-" + key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    void adminCanSeedAnOrderAsDeliveredButNotAsRefunded() throws Exception {
        String body = """
                {"orderNumber":"%s","customerId":"%s","itemSummary":"Lamp","amount":999.00,"status":"%s"}
                """;
        String number = "ORD-" + (100000 + (int) (Math.random() * 899999));
        mvc.perform(post("/api/tools/orders").header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(number, UUID.randomUUID(), "DELIVERED")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DELIVERED"));
        mvc.perform(post("/api/tools/orders").header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(number + "9", UUID.randomUUID(), "REFUNDED")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS"));
    }

    private String newOrder(String amount) throws Exception {
        return newOrder(amount, admin);
    }

    private String newOrder(String amount, AuthenticatedUser creator) throws Exception {
        String number = "ORD-" + (100000 + (int) (Math.random() * 899999));
        mvc.perform(post("/api/tools/orders")
                        .header("Authorization", bearer(creator))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderNumber":"%s","customerId":"%s","itemSummary":"Test item","amount":%s}
                                """.formatted(number, UUID.randomUUID(), amount)))
                .andExpect(status().isCreated());
        return number;
    }

    private String bearer(AuthenticatedUser user) {
        return "Bearer " + jwt.issueAccessToken(user);
    }

    private static AuthenticatedUser user(Role role) {
        return new AuthenticatedUser(UUID.randomUUID(), role.name().toLowerCase() + "@test.local", role);
    }
}
