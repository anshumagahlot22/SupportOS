package com.supportos.ticket.analytics;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.JwtService;
import com.supportos.common.security.Role;
import com.supportos.ticket.IntegrationTestBase;
import com.supportos.ticket.analytics.AnalyticsService.AnalyticsSummary;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.api.TicketDtos.TicketCreatedResponse;
import com.supportos.ticket.domain.SenderType;
import com.supportos.ticket.domain.TicketStatus;
import com.supportos.ticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "supportos.jwt.secret=" + IntegrationTestBase.SECRET)
@AutoConfigureMockMvc
class AnalyticsIntegrationTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwt;
    @Autowired
    TicketService tickets;
    @Autowired
    AnalyticsService analytics;

    private final AuthenticatedUser customer = user(Role.CUSTOMER);
    private final AuthenticatedUser agent = user(Role.AGENT);

    @Test
    void countsTicketsTheAiResolvedWithoutAHuman() {
        AnalyticsSummary before = analytics.summary(1);

        TicketCreatedResponse aiOnly = open();
        tickets.postAutomatedMessage(aiOnly.conversationId(), SenderType.AI, "Earbuds have a 7-day return window.");
        tickets.changeStatus(agent, aiOnly.ticket().id(), TicketStatus.RESOLVED);

        TicketCreatedResponse human = open();
        tickets.postMessage(agent, human.conversationId(), "I've arranged a pickup for you.");
        tickets.changeStatus(agent, human.ticket().id(), TicketStatus.RESOLVED);

        open(); // still open

        AnalyticsSummary after = analytics.summary(1);
        assertThat(after.tickets() - before.tickets()).isEqualTo(3);
        assertThat(after.resolved() - before.resolved()).isEqualTo(2);
        assertThat(after.autoResolved() - before.autoResolved()).isEqualTo(1);
        assertThat(after.openNow() - before.openNow()).isEqualTo(1);
        assertThat(after.medianFirstReplySeconds()).isNotNull();
        assertThat(after.medianFirstHumanResponseSeconds()).isNotNull();
    }

    @Test
    void onlyAdminsSeeAnalytics() throws Exception {
        mvc.perform(get("/api/analytics/summary").header("Authorization", "Bearer " + jwt.issueAccessToken(agent)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/analytics/summary?days=7")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(user(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days").value(7));
    }

    private TicketCreatedResponse open() {
        return tickets.create(customer, new CreateTicketRequest("Return", "Can I return my earbuds?", null));
    }

    private static AuthenticatedUser user(Role role) {
        return new AuthenticatedUser(UUID.randomUUID(), role.name().toLowerCase() + "@test.local", role);
    }
}
