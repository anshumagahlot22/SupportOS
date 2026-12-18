package com.supportos.ticket.chat;

import com.supportos.ticket.service.ChatMessagePosted;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Pushes saved messages to subscribers only after the transaction commits, so a client
 * never sees a message that was rolled back.
 */
@Component
public class ChatBroadcaster {

    private final SimpMessagingTemplate messaging;

    public ChatBroadcaster(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @TransactionalEventListener
    public void onMessagePosted(ChatMessagePosted event) {
        messaging.convertAndSend(StompAuthInterceptor.CONVERSATION_TOPIC + event.message().conversationId(),
                event.message());
    }
}
