package com.supportos.ticket.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "supportos.jwt")
public record JwtProperties(@NotBlank String secret, Duration accessTokenTtl) {
}
