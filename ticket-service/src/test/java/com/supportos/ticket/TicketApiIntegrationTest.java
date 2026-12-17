package com.supportos.ticket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "supportos.jwt.secret=" + TicketApiIntegrationTest.SECRET)
@AutoConfigureMockMvc
@Testcontainers
class TicketApiIntegrationTest {

    static final String SECRET = "integration-test-secret-longer-than-thirty-two-bytes";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JwtService jwtService;

    private final AuthenticatedUser customer = user(Role.CUSTOMER);
    private final AuthenticatedUser otherCustomer = user(Role.CUSTOMER);
    private final AuthenticatedUser agent = user(Role.AGENT);

    @Test
    void customerOpensTicketWithFirstMessage() throws Exception {
        JsonNode created = json(createTicket(customer).andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticket.status").value("OPEN"))
                .andExpect(jsonPath("$.ticket.priority").value("MEDIUM")));

        String conversationId = created.get("conversationId").asText();
        mvc.perform(get("/api/conversations/{id}/messages", conversationId).header("Authorization", bearer(customer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].senderType").value("CUSTOMER"))
                .andExpect(jsonPath("$.content[0].content").value("My order arrived damaged"));
    }

    @Test
    void customerCannotSeeSomeoneElsesTicket() throws Exception {
        String ticketId = json(createTicket(customer)).at("/ticket/id").asText();

        mvc.perform(get("/api/tickets/{id}", ticketId).header("Authorization", bearer(otherCustomer)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/tickets/{id}", ticketId).header("Authorization", bearer(agent)))
                .andExpect(status().isOk());
    }

    @Test
    void customerListShowsOnlyOwnTickets() throws Exception {
        AuthenticatedUser fresh = user(Role.CUSTOMER);
        createTicket(fresh).andExpect(status().isCreated());
        createTicket(otherCustomer).andExpect(status().isCreated());

        mvc.perform(get("/api/tickets").header("Authorization", bearer(fresh)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1));
    }

    @Test
    void agentMovesTicketThroughValidStatesOnly() throws Exception {
        String ticketId = json(createTicket(customer)).at("/ticket/id").asText();

        changeStatus(customer, ticketId, "RESOLVED").andExpect(status().isForbidden());
        changeStatus(agent, ticketId, "WAITING_ON_AGENT").andExpect(status().isOk());
        changeStatus(agent, ticketId, "RESOLVED").andExpect(status().isOk())
                .andExpect(jsonPath("$.resolvedAt").exists());
        changeStatus(agent, ticketId, "CLOSED").andExpect(status().isOk());
        changeStatus(agent, ticketId, "OPEN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
    }

    @Test
    void agentReplySetsFirstResponseAndClosedConversationRejectsMessages() throws Exception {
        JsonNode created = json(createTicket(customer));
        String ticketId = created.at("/ticket/id").asText();
        String conversationId = created.get("conversationId").asText();

        postMessage(agent, conversationId, "Sorry about that, checking now").andExpect(status().isCreated())
                .andExpect(jsonPath("$.senderType").value("AGENT"));
        mvc.perform(get("/api/tickets/{id}", ticketId).header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.firstResponseAt").exists());

        changeStatus(agent, ticketId, "CLOSED").andExpect(status().isOk());
        postMessage(customer, conversationId, "Hello?").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONVERSATION_ENDED"));
    }

    @Test
    void agentCanOnlyAssignToSelf() throws Exception {
        String ticketId = json(createTicket(customer)).at("/ticket/id").asText();

        assign(agent, ticketId, UUID.randomUUID()).andExpect(status().isForbidden());
        assign(agent, ticketId, agent.userId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.assignedAgentId").value(agent.userId().toString()));
    }

    @Test
    void requestsWithoutTokenAreRejected() throws Exception {
        mvc.perform(get("/api/tickets")).andExpect(status().isUnauthorized());
    }

    @Test
    void clientMistakesReturn4xxNot500() throws Exception {
        String ticketId = json(createTicket(customer)).at("/ticket/id").asText();

        mvc.perform(patch("/api/tickets/{id}", ticketId).header("Authorization", bearer(agent)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(get("/api/tickets/not-a-uuid").header("Authorization", bearer(agent)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        mvc.perform(patch("/api/tickets/{id}/status", ticketId).header("Authorization", bearer(agent))
                        .contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    private ResultActions createTicket(AuthenticatedUser who) throws Exception {
        return mvc.perform(post("/api/tickets").header("Authorization", bearer(who))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"Damaged parcel\",\"message\":\"My order arrived damaged\"}"));
    }

    private ResultActions changeStatus(AuthenticatedUser who, String ticketId, String status) throws Exception {
        return mvc.perform(patch("/api/tickets/{id}/status", ticketId).header("Authorization", bearer(who))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"));
    }

    private ResultActions assign(AuthenticatedUser who, String ticketId, UUID agentId) throws Exception {
        return mvc.perform(patch("/api/tickets/{id}/assignee", ticketId).header("Authorization", bearer(who))
                .contentType(MediaType.APPLICATION_JSON).content("{\"agentId\":\"" + agentId + "\"}"));
    }

    private ResultActions postMessage(AuthenticatedUser who, String conversationId, String text) throws Exception {
        return mvc.perform(post("/api/conversations/{id}/messages", conversationId)
                .header("Authorization", bearer(who))
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"" + text + "\"}"));
    }

    private String bearer(AuthenticatedUser who) {
        return "Bearer " + jwtService.issueAccessToken(who);
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static AuthenticatedUser user(Role role) {
        UUID id = UUID.randomUUID();
        return new AuthenticatedUser(id, role.name().toLowerCase() + "-" + id + "@example.com", role);
    }
}
