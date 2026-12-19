package com.supportos.gateway;

import com.sun.net.httpserver.HttpServer;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "supportos.jwt.secret=gateway-test-secret-longer-than-thirty-two-bytes")
class GatewayRoutingTest {

    /** Stand-in for the downstream services: records headers it receives and returns 200. */
    static final HttpServer downstream;
    static final Map<String, String> lastHeaders = new ConcurrentHashMap<>();
    static final AtomicInteger hits = new AtomicInteger();

    static {
        try {
            downstream = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        downstream.createContext("/", exchange -> {
            hits.incrementAndGet();
            lastHeaders.clear();
            exchange.getRequestHeaders().forEach((k, v) -> lastHeaders.put(k.toLowerCase(), v.get(0)));
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        downstream.start();
    }

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        String uri = "http://localhost:" + downstream.getAddress().getPort();
        registry.add("supportos.gateway.auth-service-uri", () -> uri);
        registry.add("supportos.gateway.ticket-service-uri", () -> uri);
        registry.add("supportos.gateway.tools-service-uri", () -> uri);
        registry.add("supportos.gateway.ai-service-uri", () -> uri);
    }

    @AfterAll
    static void stop() {
        downstream.stop(0);
    }

    @Autowired
    WebTestClient client;

    @Autowired
    JwtService jwtService;

    @BeforeEach
    void reset() {
        hits.set(0);
        lastHeaders.clear();
    }

    @Test
    void protectedRouteWithoutTokenIsRejectedAtTheEdge() {
        client.get().uri("/api/tickets").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");

        assertThat(hits.get()).isZero();
    }

    @Test
    void validTokenIsForwardedWithIdentityHeaders() {
        AuthenticatedUser agent = new AuthenticatedUser(UUID.randomUUID(), "agent@example.com", Role.AGENT);

        client.get().uri("/api/tickets")
                .header("Authorization", "Bearer " + jwtService.issueAccessToken(agent))
                .header(JwtAuthGlobalFilter.USER_ROLE_HEADER, "ADMIN") // spoof attempt
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists(CorrelationIdFilter.HEADER);

        assertThat(lastHeaders).containsEntry("x-user-id", agent.userId().toString())
                .containsEntry("x-user-role", "AGENT")
                .containsKey("x-correlation-id");
    }

    @Test
    void loginIsPublicAndSpoofedIdentityHeadersAreStripped() {
        client.post().uri("/api/auth/login")
                .header(JwtAuthGlobalFilter.USER_ID_HEADER, UUID.randomUUID().toString())
                .bodyValue("{}")
                .exchange()
                .expectStatus().isOk();

        assertThat(hits.get()).isEqualTo(1);
        assertThat(lastHeaders).doesNotContainKeys("x-user-id", "x-user-role");
    }

    @Test
    void tamperedTokenIsRejected() {
        client.get().uri("/api/tickets")
                .header("Authorization", "Bearer abc.def.ghi")
                .exchange()
                .expectStatus().isUnauthorized();

        assertThat(hits.get()).isZero();
    }

    @Test
    void toolsRouteNeedsTokenAndIsForwarded() {
        client.get().uri("/api/tools/orders/ORD-1001").exchange().expectStatus().isUnauthorized();
        assertThat(hits.get()).isZero();

        AuthenticatedUser agent = new AuthenticatedUser(UUID.randomUUID(), "agent@example.com", Role.AGENT);
        client.get().uri("/api/tools/orders/ORD-1001")
                .header("Authorization", "Bearer " + jwtService.issueAccessToken(agent))
                .exchange()
                .expectStatus().isOk();
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void aiRouteNeedsTokenAndIsForwarded() {
        client.post().uri("/api/ai/answer").exchange().expectStatus().isUnauthorized();
        assertThat(hits.get()).isZero();

        AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), "priya@example.com", Role.CUSTOMER);
        client.post().uri("/api/ai/answer")
                .header("Authorization", "Bearer " + jwtService.issueAccessToken(customer))
                .exchange()
                .expectStatus().isOk();
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void webSocketHandshakePathIsPublicAtTheEdge() {
        client.get().uri("/ws").exchange().expectStatus().isOk();
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void incomingCorrelationIdIsKept() {
        client.post().uri("/api/auth/login")
                .header(CorrelationIdFilter.HEADER, "trace-123")
                .bodyValue("{}")
                .exchange()
                .expectHeader().valueEquals(CorrelationIdFilter.HEADER, "trace-123");

        assertThat(lastHeaders).containsEntry("x-correlation-id", "trace-123");
    }
}
