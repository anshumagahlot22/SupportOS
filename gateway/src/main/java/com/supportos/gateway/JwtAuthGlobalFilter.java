package com.supportos.gateway;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.InvalidTokenException;
import com.supportos.common.security.JwtService;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;

/**
 * Edge authentication. Rejects requests without a valid access token before they reach
 * any service, and forwards the caller's id and role as headers for logging and rate limits.
 * Services still verify the token themselves; these headers are informational only.
 */
@Component
public class JwtAuthGlobalFilter implements GlobalFilter, Ordered {

    public static final String USER_ID_HEADER = "X-User-Id";
    public static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String BEARER = "Bearer ";
    private static final Set<String> PUBLIC_POST_PATHS =
            Set.of("/api/auth/register", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout");

    private final JwtService jwtService;

    public JwtAuthGlobalFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        // Never trust identity headers coming from outside.
        ServerWebExchange cleaned = exchange.mutate()
                .request(r -> r.headers(h -> {
                    h.remove(USER_ID_HEADER);
                    h.remove(USER_ROLE_HEADER);
                }))
                .build();

        if (isPublic(request)) {
            return chain.filter(cleaned);
        }

        String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)) {
            return unauthorized(exchange, "Missing bearer token");
        }
        AuthenticatedUser user;
        try {
            user = jwtService.parse(header.substring(BEARER.length()));
        } catch (InvalidTokenException e) {
            return unauthorized(exchange, "Invalid or expired access token");
        }
        ServerWebExchange withIdentity = cleaned.mutate()
                .request(r -> r.headers(h -> {
                    h.set(USER_ID_HEADER, user.userId().toString());
                    h.set(USER_ROLE_HEADER, user.role().name());
                }))
                .build();
        return chain.filter(withIdentity);
    }

    private static boolean isPublic(ServerHttpRequest request) {
        String path = request.getPath().pathWithinApplication().value();
        if (request.getMethod() == HttpMethod.OPTIONS) {
            return true;
        }
        if (path.startsWith("/actuator/health")) {
            return true;
        }
        // Browsers cannot send headers on a WebSocket handshake; ticket-service checks the
        // JWT in the STOMP CONNECT frame instead.
        if (request.getMethod() == HttpMethod.GET && (path.equals("/ws") || path.startsWith("/ws/"))) {
            return true;
        }
        return request.getMethod() == HttpMethod.POST && PUBLIC_POST_PATHS.contains(path);
    }

    private static Mono<Void> unauthorized(ServerWebExchange exchange, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = """
                {"timestamp":"%s","status":401,"code":"UNAUTHORIZED","message":"%s","path":"%s","fieldErrors":{}}"""
                .formatted(Instant.now(), message, exchange.getRequest().getPath().value().replace("\"", ""));
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        // After the correlation id filter, before routing.
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
