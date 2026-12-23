package com.supportos.gateway;

import com.supportos.common.security.JwtService;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.time.Duration;
import java.util.List;

@Configuration
public class GatewayConfig {

    @Bean
    JwtService jwtService(GatewayProperties props) {
        return new JwtService(props.jwt().secret(), props.jwt().accessTokenTtl());
    }

    @Bean
    RouteLocator routes(RouteLocatorBuilder builder, GatewayProperties props) {
        String auth = props.gateway().authServiceUri();
        String ticket = props.gateway().ticketServiceUri();
        String tools = props.gateway().toolsServiceUri();
        String ai = props.gateway().aiServiceUri();
        return builder.routes()
                .route("auth-service", r -> r.path("/api/auth/**", "/api/admin/users/**").uri(auth))
                .route("ticket-service", r -> r.path("/api/tickets/**", "/api/conversations/**", "/api/analytics/**").uri(ticket))
                // WebSocket upgrade requests on an http:// route are proxied as ws:// by the gateway.
                .route("ticket-chat", r -> r.path("/ws/**").uri(ticket))
                .route("tools-api", r -> r.path("/api/tools/**").uri(tools))
                .route("ai-service", r -> r.path("/api/ai/**").uri(ai))
                .build();
    }

    @Bean
    CorsWebFilter corsWebFilter(GatewayProperties props) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(props.gateway().allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE,
                CorrelationIdFilter.HEADER, "Idempotency-Key"));
        cors.setExposedHeaders(List.of(CorrelationIdFilter.HEADER));
        cors.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return new CorsWebFilter(source);
    }
}
