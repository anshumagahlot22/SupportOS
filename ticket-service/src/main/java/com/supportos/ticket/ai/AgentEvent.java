package com.supportos.ticket.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One server-sent event from the ai-service agent stream. */
public sealed interface AgentEvent {

    /** A graph node finished, e.g. "classify" or "lookup_order"; used for the typing indicator. */
    record Step(String node) implements AgentEvent {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Reply(String reply, boolean needsHuman, String escalationReason, PendingApproval pendingApproval)
            implements AgentEvent {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PendingApproval(String approvalId, String orderNumber, String amount) {
    }
}
