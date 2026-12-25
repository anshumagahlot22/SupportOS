package com.supportos.ticket.api;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.ticket.api.TicketDtos.AssignRequest;
import com.supportos.ticket.api.TicketDtos.ChangeStatusRequest;
import com.supportos.ticket.api.TicketDtos.ConversationResponse;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.api.TicketDtos.TicketCreatedResponse;
import com.supportos.ticket.api.TicketDtos.TicketPage;
import com.supportos.ticket.api.TicketDtos.TicketResponse;
import com.supportos.ticket.domain.TicketStatus;
import com.supportos.ticket.service.TicketService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tickets")
public class TicketController {

    private final TicketService tickets;

    public TicketController(TicketService tickets) {
        this.tickets = tickets;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TicketCreatedResponse create(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody CreateTicketRequest request) {
        return tickets.create(user, request);
    }

    @GetMapping
    public TicketPage list(@AuthenticationPrincipal AuthenticatedUser user,
                           @RequestParam(required = false) TicketStatus status,
                           @RequestParam(defaultValue = "false") boolean assignedToMe,
                           @RequestParam(defaultValue = "false") boolean includeTotal,
                           @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
                           Pageable pageable) {
        return tickets.list(user, status, assignedToMe, pageable, includeTotal);
    }

    @GetMapping("/{id}")
    public TicketResponse get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return tickets.get(user, id);
    }

    @PatchMapping("/{id}/status")
    public TicketResponse changeStatus(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                       @Valid @RequestBody ChangeStatusRequest request) {
        return tickets.changeStatus(user, id, request.status());
    }

    @PatchMapping("/{id}/assignee")
    public TicketResponse assign(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                 @Valid @RequestBody AssignRequest request) {
        return tickets.assign(user, id, request.agentId());
    }

    @GetMapping("/{id}/conversations")
    public List<ConversationResponse> conversations(@AuthenticationPrincipal AuthenticatedUser user,
                                                    @PathVariable UUID id) {
        return tickets.conversations(user, id);
    }
}
