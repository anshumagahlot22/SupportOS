package com.supportos.ticket.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Flux;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** Calls POST /api/ai/agent/stream and turns the server-sent events into {@link AgentEvent}s. */
@Component
public class AiAgentClient {

    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE = new ParameterizedTypeReference<>() {
    };

    private final WebClient webClient;
    private final JwtService jwtService;
    private final ObjectMapper mapper;
    private final AiProperties props;

    public AiAgentClient(WebClient.Builder builder, JwtService jwtService, ObjectMapper mapper, AiProperties props) {
        this.webClient = builder.baseUrl(props.baseUrl()).build();
        this.jwtService = jwtService;
        this.mapper = mapper;
        this.props = props;
    }

    public Flux<AgentEvent> stream(UUID customerId, UUID conversationId, UUID messageId, String content) {
        // A short-lived token for the customer, so ai-service applies that customer's own permissions
        // (their orders only). Trade-off: ticket-service can mint customer tokens because it shares the
        // signing secret; a token-exchange endpoint on auth-service would avoid that.
        String token = jwtService.issueAccessToken(new AuthenticatedUser(customerId, "", Role.CUSTOMER));
        return webClient.post()
                .uri("/api/ai/agent/stream")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(Map.of("message", content, "conversationId", conversationId.toString(),
                        "messageId", messageId.toString()))
                .retrieve()
                .bodyToFlux(SSE)
                // Retrying is safe: the same messageId makes the agent replay a refund instead of repeating it
                .retryWhen(Retry.backoff(props.connectRetries(), Duration.ofMillis(300))
                        .filter(WebClientRequestException.class::isInstance))
                .timeout(props.eventTimeout())
                .<AgentEvent>handle((event, sink) -> {
                    try {
                        if ("step".equals(event.event())) {
                            sink.next(new AgentEvent.Step(mapper.readTree(event.data()).path("node").asText()));
                        } else if ("reply".equals(event.event())) {
                            sink.next(mapper.readValue(event.data(), AgentEvent.Reply.class));
                        }
                    } catch (JsonProcessingException e) {
                        sink.error(e);
                    }
                })
                .takeUntil(AgentEvent.Reply.class::isInstance);
    }
}
