package com.supportos.ticket.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.supportos.ticket.domain.Conversation;
import com.supportos.ticket.domain.Message;
import com.supportos.ticket.domain.SenderType;
import com.supportos.ticket.domain.Ticket;
import com.supportos.ticket.domain.TicketPriority;
import com.supportos.ticket.domain.TicketStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TicketDtos {

    private TicketDtos() {
    }

    public record CreateTicketRequest(
            @NotBlank @Size(max = 200) String subject,
            @NotBlank @Size(max = 4000) String message,
            TicketPriority priority) {
    }

    public record ChangeStatusRequest(@NotNull TicketStatus status) {
    }

    public record AssignRequest(@NotNull UUID agentId) {
    }

    public record PostMessageRequest(@NotBlank @Size(max = 4000) String content) {
    }

    public record TicketResponse(UUID id, UUID customerId, String subject, TicketStatus status,
                                 TicketPriority priority, String category, UUID assignedAgentId,
                                 Instant createdAt, Instant updatedAt, Instant firstResponseAt,
                                 Instant resolvedAt, long version) {

        public static TicketResponse from(Ticket t) {
            return new TicketResponse(t.getId(), t.getCustomerId(), t.getSubject(), t.getStatus(), t.getPriority(),
                    t.getCategory(), t.getAssignedAgentId(), t.getCreatedAt(), t.getUpdatedAt(),
                    t.getFirstResponseAt(), t.getResolvedAt(), t.getVersion() == null ? 0 : t.getVersion());
        }
    }

    public record TicketCreatedResponse(TicketResponse ticket, UUID conversationId) {
    }

    public record ConversationResponse(UUID id, UUID ticketId, Conversation.Status status, Instant startedAt,
                                       Instant endedAt) {

        public static ConversationResponse from(Conversation c) {
            return new ConversationResponse(c.getId(), c.getTicket().getId(), c.getStatus(), c.getStartedAt(),
                    c.getEndedAt());
        }
    }

    public record MessageResponse(UUID id, UUID conversationId, SenderType senderType, UUID senderId,
                                  String content, Instant createdAt) {

        public static MessageResponse from(Message m) {
            return new MessageResponse(m.getId(), m.getConversation().getId(), m.getSenderType(), m.getSenderId(),
                    m.getContent(), m.getCreatedAt());
        }
    }

    /**
     * One page of tickets. Totals are filled only when asked for ({@code includeTotal=true}),
     * because counting every matching ticket costs far more than reading one page.
     */
    public record TicketPage(List<TicketResponse> content, PageInfo page) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PageInfo(int size, int number, boolean hasNext, Long totalElements, Integer totalPages) {
    }
}
