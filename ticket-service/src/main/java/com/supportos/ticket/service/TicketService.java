package com.supportos.ticket.service;

import com.supportos.common.events.TicketEvent;
import com.supportos.common.events.TicketEventType;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.Role;
import com.supportos.common.web.ApiException;
import com.supportos.ticket.api.TicketDtos.ConversationResponse;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.api.TicketDtos.MessageResponse;
import com.supportos.ticket.api.TicketDtos.TicketCreatedResponse;
import com.supportos.ticket.api.TicketDtos.PageInfo;
import com.supportos.ticket.api.TicketDtos.TicketPage;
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
import com.supportos.ticket.outbox.OutboxWriter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
public class TicketService {

    private final TicketRepository tickets;
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final TicketStatusChangeRepository history;
    private final OutboxWriter outbox;
    private final ApplicationEventPublisher appEvents;
    private final Clock clock = Clock.systemUTC();

    public TicketService(TicketRepository tickets, ConversationRepository conversations, MessageRepository messages,
                         TicketStatusChangeRepository history, OutboxWriter outbox,
                         ApplicationEventPublisher appEvents) {
        this.tickets = tickets;
        this.conversations = conversations;
        this.messages = messages;
        this.history = history;
        this.outbox = outbox;
        this.appEvents = appEvents;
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
        Message first = messages.save(
                new Message(conversation, SenderType.CUSTOMER, user.userId(), req.message().trim(), now));
        outbox.append(event(TicketEventType.TICKET_CREATED, ticket, user, now)
                .conversation(conversation.getId())
                .message(first.getId())
                .build());
        appEvents.publishEvent(new ChatMessagePosted(MessageResponse.from(first)));
        return new TicketCreatedResponse(TicketResponse.from(ticket), conversation.getId());
    }

    @Transactional(readOnly = true)
    public TicketPage list(AuthenticatedUser user, TicketStatus status, boolean assignedToMe,
                           Pageable pageable, boolean includeTotal) {
        Specification<Ticket> spec = (root, q, cb) -> cb.conjunction();
        if (!user.isStaff()) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("customerId"), user.userId()));
        } else if (assignedToMe) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("assignedAgentId"), user.userId()));
        }
        if (status != null) {
            Specification<Ticket> byStatus = (root, q, cb) -> cb.equal(root.get("status"), status);
            spec = spec.and(byStatus);
        }
        if (includeTotal) {
            Page<Ticket> page = tickets.findAll(spec, pageable);
            return new TicketPage(page.map(TicketResponse::from).getContent(),
                    new PageInfo(pageable.getPageSize(), pageable.getPageNumber(), page.hasNext(),
                            page.getTotalElements(), page.getTotalPages()));
        }
        // Read one row more than the page: that answers "is there a next page" without a count(*)
        List<Ticket> rows = tickets.findPagePlusOne(spec, pageable);
        boolean hasNext = rows.size() > pageable.getPageSize();
        List<TicketResponse> content = rows.stream().limit(pageable.getPageSize()).map(TicketResponse::from).toList();
        return new TicketPage(content, new PageInfo(pageable.getPageSize(), pageable.getPageNumber(), hasNext, null, null));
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
            outbox.append(event(TicketEventType.STATUS_CHANGED, ticket, user, now).detail(previous.name()).build());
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

    /** The newest page of a conversation, returned oldest first so it reads like a chat. */
    @Transactional(readOnly = true)
    public Page<MessageResponse> latestMessages(AuthenticatedUser user, UUID conversationId, Pageable pageable) {
        loadVisibleConversation(user, conversationId);
        Page<Message> newestFirst = messages.findByConversationIdOrderByCreatedAtDesc(conversationId,
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
        List<MessageResponse> chatOrder = new ArrayList<>(newestFirst.map(MessageResponse::from).getContent());
        Collections.reverse(chatOrder);
        return new PageImpl<>(chatOrder, newestFirst.getPageable(), newestFirst.getTotalElements());
    }

    @Transactional
    public MessageResponse postMessage(AuthenticatedUser user, UUID conversationId, String content) {
        Conversation conversation = loadVisibleConversation(user, conversationId);
        if (conversation.getStatus() != Conversation.Status.ACTIVE) {
            throw ApiException.conflict("CONVERSATION_ENDED", "This conversation has ended");
        }
        Instant now = clock.instant();
        SenderType sender = user.isStaff() ? SenderType.AGENT : SenderType.CUSTOMER;
        Ticket ticket = conversation.getTicket();
        if (sender == SenderType.AGENT) {
            ticket.recordStaffReply(now);
        }
        Message message = messages.save(new Message(conversation, sender, user.userId(), content.trim(), now));
        TicketEventType type = sender == SenderType.AGENT ? TicketEventType.AGENT_REPLIED : TicketEventType.MESSAGE_POSTED;
        outbox.append(event(type, ticket, user, now)
                .conversation(conversation.getId())
                .message(message.getId())
                .detail(sender.name())
                .build());

        MessageResponse response = MessageResponse.from(message);
        // Delivered to WebSocket subscribers only after this transaction commits.
        appEvents.publishEvent(new ChatMessagePosted(response));
        return response;
    }

    /**
     * Posts a message from the AI assistant or the system (no human sender). Does nothing if the
     * conversation has ended meanwhile. Does not count as a staff reply for the first-response SLA.
     */
    @Transactional
    public MessageResponse postAutomatedMessage(UUID conversationId, SenderType sender, String content) {
        if (sender != SenderType.AI && sender != SenderType.SYSTEM) {
            throw new IllegalArgumentException("Automated messages come from AI or SYSTEM");
        }
        Conversation conversation = conversations.findById(conversationId)
                .orElseThrow(() -> ApiException.notFound("Conversation not found"));
        if (conversation.getStatus() != Conversation.Status.ACTIVE) {
            return null;
        }
        Instant now = clock.instant();
        Ticket ticket = conversation.getTicket();
        Message message = messages.save(new Message(conversation, sender, null, content.trim(), now));
        outbox.append(TicketEvent.of(TicketEventType.MESSAGE_POSTED, ticket.getId(), now)
                .customer(ticket.getCustomerId())
                .status(ticket.getStatus().name())
                .priority(ticket.getPriority().name())
                .conversation(conversationId)
                .message(message.getId())
                .detail(sender.name())
                .build());
        MessageResponse response = MessageResponse.from(message);
        appEvents.publishEvent(new ChatMessagePosted(response));
        return response;
    }

    /** True when the user may read this conversation; used to authorise WebSocket subscriptions. */
    @Transactional(readOnly = true)
    public boolean canView(AuthenticatedUser user, UUID conversationId) {
        try {
            loadVisibleConversation(user, conversationId);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    private static TicketEvent.Builder event(TicketEventType type, Ticket ticket, AuthenticatedUser actor,
                                             Instant now) {
        return TicketEvent.of(type, ticket.getId(), now)
                .customer(ticket.getCustomerId())
                .actor(actor.userId())
                .status(ticket.getStatus().name())
                .priority(ticket.getPriority().name());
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
