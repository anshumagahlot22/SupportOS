package com.supportos.ticket.ai;

/**
 * Sent on /topic/conversations/{id}/ai so the chat can show "assistant is typing" and when the
 * conversation moves to a person. Never stored.
 */
public record AiStatus(Type type, String detail) {

    public enum Type { THINKING, HANDOVER, UNAVAILABLE }
}
