package com.supportos.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "supportos.auth")
public record AuthProperties(Duration refreshTokenTtl, String bootstrapAdminEmail, String bootstrapAdminPassword) {
}
