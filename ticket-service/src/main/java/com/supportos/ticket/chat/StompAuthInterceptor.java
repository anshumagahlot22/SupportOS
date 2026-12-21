package com.supportos.ticket.chat;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.InvalidTokenException;
import com.supportos.common.security.JwtService;
import com.supportos.ticket.service.TicketService;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Authenticates and authorises STOMP frames. Browsers cannot set headers on the WebSocket
 * handshake, so the JWT travels in the STOMP CONNECT frame's Authorization header instead.
 * Throwing here makes Spring answer with an ERROR frame and close the session.
 */
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

    static final String CONVERSATION_TOPIC = "/topic/conversations/";
    private static final Pattern CONVERSATION = Pattern.compile("^/topic/conversations/([0-9a-fA-F-]{36})(/ai)?$");
    private static final Pattern SEND = Pattern.compile("^/app/conversations/([0-9a-fA-F-]{36})/send$");
    private static final String ERRORS_QUEUE = "/user/queue/errors";
    private static final String BEARER = "Bearer ";

    private final JwtService jwtService;
    private final TicketService tickets;

    public StompAuthInterceptor(JwtService jwtService, TicketService tickets) {
        this.jwtService = jwtService;
        this.tickets = tickets;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        switch (accessor.getCommand()) {
            case CONNECT -> accessor.setUser(new StompPrincipal(authenticate(accessor)));
            case SUBSCRIBE -> authoriseSubscribe(currentUser(accessor), accessor.getDestination());
            case SEND -> authoriseSend(accessor.getDestination());
            default -> { }
        }
        return message;
    }

    private AuthenticatedUser authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith(BEARER)) {
            throw new MessageDeliveryException("UNAUTHORIZED: missing bearer token");
        }
        try {
            return jwtService.parse(header.substring(BEARER.length()));
        } catch (InvalidTokenException e) {
            throw new MessageDeliveryException("UNAUTHORIZED: invalid token");
        }
    }

    private void authoriseSubscribe(AuthenticatedUser user, String destination) {
        if (ERRORS_QUEUE.equals(destination)) {
            return;
        }
        Matcher m = destination == null ? null : CONVERSATION.matcher(destination);
        // Same answer for "not yours" and "does not exist", so ids cannot be probed.
        if (m == null || !m.matches() || !tickets.canView(user, UUID.fromString(m.group(1)))) {
            throw new MessageDeliveryException("FORBIDDEN: cannot subscribe to " + destination);
        }
    }

    private static void authoriseSend(String destination) {
        if (destination == null || !SEND.matcher(destination).matches()) {
            throw new MessageDeliveryException("FORBIDDEN: cannot send to " + destination);
        }
    }

    private static AuthenticatedUser currentUser(StompHeaderAccessor accessor) {
        if (accessor.getUser() instanceof StompPrincipal p) {
            return p.user();
        }
        throw new MessageDeliveryException("UNAUTHORIZED: not connected");
    }
}
