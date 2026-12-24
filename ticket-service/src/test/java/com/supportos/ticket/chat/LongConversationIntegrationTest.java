package com.supportos.ticket.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.domain.SenderType;
import com.supportos.ticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Bug round 2 (chat reliability): the chat loaded the first page of messages, oldest first.
 * Past 200 messages the newest never showed, and the reload after a reconnect couldn't bring
 * back what was sent while offline. {@code latest=true} returns the newest page, oldest first.
 */
@SpringBootTest(properties = "supportos.jwt.secret=" + IntegrationTestBase.SECRET)
@AutoConfigureMockMvc
class LongConversationIntegrationTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwt;
    @Autowired
    TicketService tickets;
    @Autowired
    ObjectMapper mapper;

    @Test
    void latestPageHoldsTheNewestMessagesInChatOrder() throws Exception {
        AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), "long@test.local", Role.CUSTOMER);
        UUID conversationId = tickets.create(customer, new CreateTicketRequest("Long chat", "message 0", null))
                .conversationId();
        for (int i = 1; i <= 204; i++) {
            tickets.postAutomatedMessage(conversationId, SenderType.AI, "message " + i);
        }
        String bearer = "Bearer " + jwt.issueAccessToken(customer);

        JsonNode firstPage = page(conversationId, bearer, "");
        assertThat(firstPage.get(199).get("content").asText()).isEqualTo("message 199"); // the old behaviour, unchanged

        JsonNode latest = page(conversationId, bearer, "&latest=true");
        assertThat(latest).hasSize(200);
        assertThat(latest.get(0).get("content").asText()).isEqualTo("message 5");
        assertThat(latest.get(199).get("content").asText()).isEqualTo("message 204");
    }

    private JsonNode page(UUID conversationId, String bearer, String extra) throws Exception {
        String body = mvc.perform(get("/api/conversations/{id}/messages?size=200" + extra, conversationId)
                        .header("Authorization", bearer))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("content");
    }
}
