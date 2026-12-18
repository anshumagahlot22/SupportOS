package com.supportos.ticket.chat;

import com.supportos.common.web.ApiError;
import com.supportos.common.web.ApiException;
import com.supportos.ticket.api.TicketDtos.PostMessageRequest;
import com.supportos.ticket.service.TicketService;
import jakarta.validation.Valid;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.util.UUID;

/**
 * STOMP entry point: SEND /app/conversations/{id}/send. The saved message reaches subscribers
 * through {@link ChatBroadcaster}, the same path a REST post takes, so both stay consistent.
 */
@Controller
public class ChatController {

    private final TicketService tickets;

    public ChatController(TicketService tickets) {
        this.tickets = tickets;
    }

    @MessageMapping("/conversations/{conversationId}/send")
    public void send(@DestinationVariable UUID conversationId, @Valid @Payload PostMessageRequest request,
                     Principal principal) {
        tickets.postMessage(((StompPrincipal) principal).user(), conversationId, request.content());
    }

    @MessageExceptionHandler(ApiException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ApiError onApiError(ApiException e) {
        return ApiError.of(e.status(), e.code(), e.getMessage(), "stomp");
    }

    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ApiError onInvalid(MethodArgumentNotValidException e) {
        return ApiError.of(400, "VALIDATION_FAILED", "Message content is required (max 4000 characters)", "stomp");
    }
}
