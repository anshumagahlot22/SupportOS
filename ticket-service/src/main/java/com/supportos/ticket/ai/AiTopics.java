package com.supportos.ticket.ai;

import java.util.UUID;

public final class AiTopics {

    private AiTopics() {
    }

    public static String status(UUID conversationId) {
        return "/topic/conversations/" + conversationId + "/ai";
    }
}
