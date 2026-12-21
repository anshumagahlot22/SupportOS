package com.supportos.ticket.ai;

import com.supportos.ticket.api.TicketDtos.MessageResponse;
import com.supportos.ticket.domain.SenderType;
import com.supportos.ticket.service.ChatMessagePosted;
import com.supportos.ticket.service.TicketService;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import reactor.core.scheduler.Schedulers;

/**
 * When a customer writes in the chat, asks the AI agent for a reply and posts it into the same
 * conversation. Steps stream to the chat as a typing indicator. If the AI service is down or slow,
 * a circuit breaker stops calling it for a while and the customer is told a person will reply.
 */
@Component
public class AiReplyBridge {

    static final String FALLBACK_TEXT = "Our assistant is unavailable right now. A support agent will reply here soon.";
    private static final Logger log = LoggerFactory.getLogger(AiReplyBridge.class);

    private final AiProperties props;
    private final AiAgentClient client;
    private final TicketService tickets;
    private final SimpMessagingTemplate messaging;
    private final CircuitBreaker breaker;

    public AiReplyBridge(AiProperties props, AiAgentClient client, TicketService tickets,
                         SimpMessagingTemplate messaging, CircuitBreakerRegistry breakers) {
        this.props = props;
        this.client = client;
        this.tickets = tickets;
        this.messaging = messaging;
        this.breaker = breakers.circuitBreaker("aiService");
    }

    /** Runs after the customer's message is committed; the HTTP request has already returned. */
    @TransactionalEventListener
    public void onMessagePosted(ChatMessagePosted event) {
        MessageResponse m = event.message();
        // Only customer messages: the AI's own replies and system notes must not trigger another call
        if (!props.enabled() || m.senderType() != SenderType.CUSTOMER) {
            return;
        }
        status(m, new AiStatus(AiStatus.Type.THINKING, "received"));
        client.stream(m.senderId(), m.conversationId(), m.id(), m.content())
                .transformDeferred(CircuitBreakerOperator.of(breaker))
                .publishOn(Schedulers.boundedElastic()) // JPA below is blocking: keep it off the Netty threads
                .subscribe(e -> handle(m, e), error -> fallback(m, error));
    }

    private void handle(MessageResponse customerMessage, AgentEvent event) {
        switch (event) {
            case AgentEvent.Step step -> status(customerMessage, new AiStatus(AiStatus.Type.THINKING, step.node()));
            case AgentEvent.Reply reply -> {
                tickets.postAutomatedMessage(customerMessage.conversationId(), SenderType.AI, reply.reply());
                if (reply.needsHuman()) {
                    status(customerMessage, new AiStatus(AiStatus.Type.HANDOVER, reply.escalationReason()));
                }
            }
        }
    }

    private void fallback(MessageResponse customerMessage, Throwable error) {
        if (error instanceof CallNotPermittedException) {
            log.info("AI circuit open; skipping AI reply for conversation {}", customerMessage.conversationId());
        } else {
            log.warn("AI reply failed for conversation {}: {}", customerMessage.conversationId(), error.toString());
        }
        try {
            tickets.postAutomatedMessage(customerMessage.conversationId(), SenderType.SYSTEM, FALLBACK_TEXT);
            status(customerMessage, new AiStatus(AiStatus.Type.UNAVAILABLE, null));
        } catch (RuntimeException e) {
            log.error("Could not post the AI fallback message", e);
        }
    }

    private void status(MessageResponse m, AiStatus status) {
        messaging.convertAndSend(AiTopics.status(m.conversationId()), status);
    }
}
