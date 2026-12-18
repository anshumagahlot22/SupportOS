package com.supportos.tools.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.Duration;

@ConfigurationProperties(prefix = "supportos.tools")
public record ToolsProperties(BigDecimal agentRefundLimit, Duration idempotencyTtl) {
}
