package com.supportos.ticket.service;

import com.supportos.ticket.api.TicketDtos.MessageResponse;

/** In-process event raised when a message is saved; the chat broadcaster listens after commit. */
public record ChatMessagePosted(MessageResponse message) {
}
