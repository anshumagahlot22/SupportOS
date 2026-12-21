package com.supportos.ticket.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Bridge to the Python ai-service. {@code enabled} is off by default so tests and local runs
 * without the AI service behave as before.
 */
@ConfigurationProperties("supportos.ai")
public record AiProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("http://localhost:8090") String baseUrl,
        // longest gap allowed between two streamed events (the first one included)
        @DefaultValue("20s") Duration eventTimeout,
        // extra tries when the AI service can't be reached at all; safe because the agent is idempotent per message
        @DefaultValue("2") int connectRetries) {
}
