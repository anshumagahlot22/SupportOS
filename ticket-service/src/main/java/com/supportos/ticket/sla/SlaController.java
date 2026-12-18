package com.supportos.ticket.sla;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.ticket.service.TicketService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class SlaController {

    private final TicketService tickets;
    private final SlaTimerStore timers;
    private final SlaBreachRepository breaches;

    public SlaController(TicketService tickets, SlaTimerStore timers, SlaBreachRepository breaches) {
        this.tickets = tickets;
        this.timers = timers;
        this.breaches = breaches;
    }

    @GetMapping("/api/tickets/{id}/sla")
    @PreAuthorize("hasAnyRole('AGENT','ADMIN')")
    public SlaStatus sla(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        tickets.get(user, id);
        return new SlaStatus(
                timers.dueAt(SlaKind.FIRST_RESPONSE, id).orElse(null),
                timers.dueAt(SlaKind.RESOLUTION, id).orElse(null),
                breaches.findByTicketIdOrderByBreachedAt(id).stream()
                        .map(b -> new Breach(b.getKind(), b.getDueAt(), b.getBreachedAt()))
                        .toList());
    }

    /** Due times are null once a timer is met, cancelled or already breached. */
    public record SlaStatus(Instant firstResponseDueAt, Instant resolutionDueAt, List<Breach> breaches) {
    }

    public record Breach(SlaKind kind, Instant dueAt, Instant breachedAt) {
    }
}
