package com.supportos.ticket.api;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.ticket.api.TicketDtos.MessageResponse;
import com.supportos.ticket.api.TicketDtos.PostMessageRequest;
import com.supportos.ticket.service.TicketService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final TicketService tickets;

    public ConversationController(TicketService tickets) {
        this.tickets = tickets;
    }

    /**
     * Messages oldest first. With {@code latest=true} the page is counted from the newest end, so
     * page 0 is the most recent messages (still oldest first): what a chat window needs.
     */
    @GetMapping("/{id}/messages")
    public Page<MessageResponse> messages(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                          @RequestParam(defaultValue = "false") boolean latest,
                                          @PageableDefault(size = 50) Pageable pageable) {
        return latest ? tickets.latestMessages(user, id, pageable) : tickets.messages(user, id, pageable);
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse post(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                @Valid @RequestBody PostMessageRequest request) {
        return tickets.postMessage(user, id, request.content());
    }
}
