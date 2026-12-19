package com.supportos.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "supportos")
public record GatewayProperties(Jwt jwt, Routes gateway) {

    public record Jwt(String secret, Duration accessTokenTtl) {
    }

    public record Routes(String authServiceUri, String ticketServiceUri, String toolsServiceUri,
                         String aiServiceUri, List<String> allowedOrigins) {
    }
}
