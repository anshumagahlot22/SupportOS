package com.supportos.ticket.domain;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {

    List<Conversation> findByTicketIdOrderByStartedAtAsc(UUID ticketId);

    /** Loads the ticket in the same query, since every access check needs it. */
    @EntityGraph(attributePaths = "ticket")
    Optional<Conversation> findWithTicketById(UUID id);
}
