package com.supportos.ticket.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import com.supportos.ticket.domain.MessageRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "supportos.jwt.secret=" + IntegrationTestBase.SECRET)
class ChatWebSocketIntegrationTest extends IntegrationTestBase {

    @LocalServerPort int port;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired TestRestTemplate rest;
    @Autowired MessageRepository messages;

    private WebSocketStompClient client;
    private final AuthenticatedUser customer = user(Role.CUSTOMER);
    private final AuthenticatedUser agent = user(Role.AGENT);

    @BeforeEach
    void setUp() {
        client = new WebSocketStompClient(new StandardWebSocketClient());
        var converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(mapper);
        client.setMessageConverter(converter);
    }

    @AfterEach
    void tearDown() {
        client.stop();
    }

    @Test
    void customerSendsOverStompAndSubscriberReceivesSavedMessage() throws Exception {
        String conversationId = openTicket(customer);
        StompSession session = connect(customer, new ErrorCollector());
        BlockingQueue<JsonNode> received = subscribe(session, "/topic/conversations/" + conversationId);
        long before = messages.count();

        session.send("/app/conversations/" + conversationId + "/send", Map.of("content", "Is anyone there?"));

        JsonNode msg = received.poll(10, TimeUnit.SECONDS);
        assertThat(msg).isNotNull();
        assertThat(msg.get("content").asText()).isEqualTo("Is anyone there?");
        assertThat(msg.get("senderType").asText()).isEqualTo("CUSTOMER");
        assertThat(msg.get("id").asText()).isNotBlank();
        assertThat(messages.count()).isEqualTo(before + 1);
    }

    @Test
    void agentReplyPostedOverRestIsPushedToCustomer() throws Exception {
        String conversationId = openTicket(customer);
        StompSession session = connect(customer, new ErrorCollector());
        BlockingQueue<JsonNode> received = subscribe(session, "/topic/conversations/" + conversationId);

        var headers = new HttpHeaders();
        headers.setBearerAuth(jwt.issueAccessToken(agent));
        headers.setContentType(MediaType.APPLICATION_JSON);
        rest.postForEntity("/api/conversations/{id}/messages",
                new HttpEntity<>("{\"content\":\"Looking into it now\"}", headers), String.class, conversationId);

        JsonNode msg = received.poll(10, TimeUnit.SECONDS);
        assertThat(msg).isNotNull();
        assertThat(msg.get("senderType").asText()).isEqualTo("AGENT");
    }

    @Test
    void customerCannotSubscribeToSomeoneElsesConversation() throws Exception {
        String conversationId = openTicket(customer);
        ErrorCollector errors = new ErrorCollector();
        StompSession intruder = connect(user(Role.CUSTOMER), errors);

        intruder.subscribe("/topic/conversations/" + conversationId, new JsonFrames(new LinkedBlockingQueue<>()));

        String error = errors.frames.poll(10, TimeUnit.SECONDS);
        assertThat(error).startsWith("FORBIDDEN");
    }

    @Test
    void connectWithoutTokenIsRejected() {
        var future = client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(),
                new StompHeaders(), new StompSessionHandlerAdapter() { });
        assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
    }

    @Test
    void emptyMessageReturnsErrorToSenderOnly() throws Exception {
        String conversationId = openTicket(customer);
        StompSession session = connect(customer, new ErrorCollector());
        BlockingQueue<JsonNode> errors = subscribe(session, "/user/queue/errors");

        session.send("/app/conversations/" + conversationId + "/send", Map.of("content", ""));

        JsonNode error = errors.poll(10, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("code").asText()).isEqualTo("VALIDATION_FAILED");
    }

    private StompSession connect(AuthenticatedUser who, ErrorCollector handler) throws Exception {
        var stompHeaders = new StompHeaders();
        stompHeaders.add("Authorization", "Bearer " + jwt.issueAccessToken(who));
        return client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), stompHeaders,
                handler).get(10, TimeUnit.SECONDS);
    }

    private BlockingQueue<JsonNode> subscribe(StompSession session, String destination) throws InterruptedException {
        BlockingQueue<JsonNode> queue = new LinkedBlockingQueue<>();
        session.subscribe(destination, new JsonFrames(queue));
        Thread.sleep(300); // let the SUBSCRIBE reach the broker before anything is sent
        return queue;
    }

    private String openTicket(AuthenticatedUser who) throws Exception {
        var headers = new HttpHeaders();
        headers.setBearerAuth(jwt.issueAccessToken(who));
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = rest.postForEntity("/api/tickets",
                new HttpEntity<>("{\"subject\":\"Late order\",\"message\":\"Order is late\"}", headers),
                String.class).getBody();
        return mapper.readTree(body).get("conversationId").asText();
    }

    private static AuthenticatedUser user(Role role) {
        return new AuthenticatedUser(UUID.randomUUID(), role.name().toLowerCase() + "@test.local", role);
    }

    private static final class JsonFrames implements StompFrameHandler {
        private final BlockingQueue<JsonNode> queue;

        JsonFrames(BlockingQueue<JsonNode> queue) {
            this.queue = queue;
        }

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return JsonNode.class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            queue.add((JsonNode) payload);
        }
    }

    /** Collects the "message" header of ERROR frames the server sends. */
    private static final class ErrorCollector extends StompSessionHandlerAdapter {
        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            frames.add(String.valueOf(headers.getFirst("message")));
        }
    }
}
