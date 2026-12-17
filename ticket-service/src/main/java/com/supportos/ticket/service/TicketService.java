package com.supportos.ticket.service;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.Role;
import com.supportos.common.web.ApiException;
import com.supportos.ticket.api.TicketDtos.ConversationResponse;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.api.TicketDtos.MessageResponse;
import com.supportos.ticket.api.TicketDtos.TicketCreatedResponse;
import com.supportos.ticket.api.TicketDtos.TicketResponse;
import com.supportos.ticket.domain.Conversation;
import com.supportos.ticket.domain.ConversationRepository;
import com.supportos.ticket.domain.Message;
import com.supportos.ticket.domain.MessageRepository;
import com.supportos.ticket.domain.SenderType;
import com.supportos.ticket.domain.Ticket;
import com.supportos.ticket.domain.TicketPriority;
import com.supportos.ticket.domain.TicketRepository;
import com.supportos.ticket.domain.TicketStatus;
import com.supportos.ticket.domain.TicketStatusChange;
import com.supportos.ticket.domain.TicketStatusChangeRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TicketService {

    private final TicketRepository tickets;
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final TicketStatusChangeRepository history;
    private final Clock clock = Clock.systemUTC();

    public TicketService(TicketRepository tickets, ConversationRepository conversations, MessageRepository messages,
                         TicketStatusChangeRepository history) {
        this.tickets = tickets;
        this.conversations = conversations;
        this.messages = messages;
        this.history = history;
    }

    @Transactional
    public TicketCreatedResponse create(AuthenticatedUser user, CreateTicketRequest req) {
        if (user.role() != Role.CUSTOMER) {
            throw ApiException.forbidden("Only customers open tickets");
        }
        Instant now = clock.instant();
        TicketPriority priority = req.priority() == null ? TicketPriority.MEDIUM : req.priority();
        Ticket ticket = tickets.save(new Ticket(user.userId(), req.subject().trim(), priority));
        history.save(new TicketStatusChange(ticket.getId(), null, TicketStatus.OPEN, user.userId(), now));

        Conversation conversation = conversations.save(new Conversation(ticket, now));
        messages.save(new Message(conversation, SenderType.CUSTOMER, user.userId(), req.message().trim(), now));
        return new TicketCreatedResponse(TicketResponse.from(ticket), conversation.getId());
    }

    @Transactional(readOnly = true)
    public Page<TicketResponse> list(AuthenticatedUser user, TicketStatus status, boolean assignedToMe,
                                     Pageable pageable) {
        Specification<Ticket> spec = (root, q, cb) -> cb.conjunction();
        if (!user.isStaff()) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("customerId"), user.userId()));
        } else if (assignedToMe) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("assignedAgentId"), user.userId()));
        }
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        return tickets.findAll(spec, pageable).map(TicketResponse::from);
    }

    @Transactional(readOnly = true)
    public TicketResponse get(AuthenticatedUser user, UUID ticketId) {
        return TicketResponse.from(loadVisible(user, ticketId));
    }

    @Transactional
    public TicketResponse changeStatus(AuthenticatedUser user, UUID ticketId, TicketStatus next) {
        requireStaff(user);
        Ticket ticket = loadVisible(user, ticketId);
        Instant now = clock.instant();
        TicketStatus previous = ticket.changeStatus(next, now);
        if (previous != next) {
            history.save(new TicketStatusChange(ticket.getId(), previous, next, user.userId(), now));
        }
        if (next == TicketStatus.CLOSED) {
            conversations.findByTicketIdOrderByStartedAtAsc(ticketId).forEach(c -> c.end(now));
        }
        return TicketResponse.from(tickets.saveAndFlush(ticket));
    }

    @Transactional
    public TicketResponse assign(AuthenticatedUser user, UUID ticketId, UUID agentId) {
        requireStaff(user);
        if (user.role() == Role.AGENT && !agentId.equals(user.userId())) {
            throw ApiException.forbidden("Agents can only assign tickets to themselves");
        }
        Ticket ticket = loadVisible(user, ticketId);
        ticket.assignTo(agentId);
        return TicketResponse.from(tickets.saveAndFlush(ticket));
    }

    @Transactional(readOnly = true)
    public List<ConversationResponse> conversations(AuthenticatedUser user, UUID ticketId) {
        loadVisible(user, ticketId);
        return conversations.findByTicketIdOrderByStartedAtAsc(ticketId).stream()
                .map(ConversationResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<MessageResponse> messages(AuthenticatedUser user, UUID conversationId, Pageable pageable) {
        loadVisibleConversation(user, conversationId);
        return messages.findByConversationIdOrderByCreatedAtAsc(conversationId, pageable).map(MessageResponse::from);
    }

    @Transactional
    public MessageResponse postMessage(AuthenticatedUser user, UUID conversationId, String content) {
        Conversation conversation = loadVisibleConversation(user, conversationId);
        if (conversation.getStatus() != Conversation.Status.ACTIVE) {
            throw ApiException.conflict("CONVERSATION_ENDED", "This conversation has ended");
        }
        Instant now = clock.instant();
        SenderType sender = user.isStaff() ? SenderType.AGENT : SenderType.CUSTOMER;
        if (sender == SenderType.AGENT) {
            conversation.getTicket().recordStaffReply(now);
        }
        return MessageResponse.from(messages.save(new Message(conversation, sender, user.userId(), content.trim(), now)));
    }

    /**
     * Customers only see their own tickets. Someone else's ticket answers 404, not 403,
     * so ticket ids cannot be probed.
     */
    private Ticket loadVisible(AuthenticatedUser user, UUID ticketId) {
        Ticket ticket = tickets.findById(ticketId).orElseThrow(() -> ApiException.notFound("Ticket"));
        if (!user.isStaff() && !ticket.isOwnedBy(user.userId())) {
            throw ApiException.notFound("Ticket");
        }
        return ticket;
    }

    private Conversation loadVisibleConversation(AuthenticatedUser user, UUID conversationId) {
        Conversation conversation = conversations.findWithTicketById(conversationId)
                .orElseThrow(() -> ApiException.notFound("Conversation"));
        if (!user.isStaff() && !conversation.getTicket().isOwnedBy(user.userId())) {
            throw ApiException.notFound("Conversation");
        }
        return conversation;
    }

    private static void requireStaff(AuthenticatedUser user) {
        if (!user.isStaff()) {
            throw ApiException.forbidden("Only agents and admins can do this");
        }
    }
}
