package com.supportos.ticket.sla;

import com.supportos.ticket.domain.TicketPriority;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Map;

/** SLA targets per priority, e.g. supportos.sla.first-response.URGENT=15m. */
@ConfigurationProperties(prefix = "supportos.sla")
public record SlaProperties(Map<TicketPriority, Duration> firstResponse,
                            Map<TicketPriority, Duration> resolution,
                            Duration scanInterval,
                            @DefaultValue("sla:due:") String keyPrefix) {

    public Duration target(SlaKind kind, TicketPriority priority) {
        Duration d = (kind == SlaKind.FIRST_RESPONSE ? firstResponse : resolution).get(priority);
        if (d == null) {
            throw new IllegalStateException("No " + kind + " SLA configured for " + priority);
        }
        return d;
    }
}
