package com.supportos.ticket;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.Role;
import com.supportos.ticket.api.TicketDtos.CreateTicketRequest;
import com.supportos.ticket.api.TicketDtos.TicketPage;
import com.supportos.ticket.service.TicketService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bug round 9 (load): every ticket list call also ran {@code count(*)} for the page totals the
 * UI never shows. At 200k tickets the count took about 13 ms against 0.03 ms for the page itself,
 * so staff list calls went from 4 ms to 20 ms. The list now reads one row more than the page
 * instead, and counts only when asked with {@code includeTotal=true}.
 */
@SpringBootTest(properties = {
        "supportos.jwt.secret=" + IntegrationTestBase.SECRET,
        "spring.jpa.properties.hibernate.generate_statistics=true",
        // Statistics count every statement in the app; keep background jobs quiet while counting
        "supportos.outbox.relay-enabled=false",
        "spring.kafka.listener.auto-startup=false",
        "supportos.sla.scan-interval=1h"})
class TicketListQueryIntegrationTest extends IntegrationTestBase {

    @Autowired TicketService tickets;
    @Autowired EntityManagerFactory emf;

    private final AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), "list@test.local", Role.CUSTOMER);
    private final AuthenticatedUser agent = new AuthenticatedUser(UUID.randomUUID(), "agent@test.local", Role.AGENT);

    @Test
    void listRunsOneQueryAndSaysWhetherThereIsMore() {
        for (int i = 0; i < 3; i++) {
            tickets.create(customer, new CreateTicketRequest("Subject " + i, "Question " + i, null));
        }
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        TicketPage page = tickets.list(agent, null, false, PageRequest.of(0, 2, Sort.by(Sort.Direction.DESC, "createdAt")), false);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(1);
        assertThat(page.content()).hasSize(2);
        assertThat(page.page().hasNext()).isTrue();
        assertThat(page.page().totalElements()).isNull();
    }

    @Test
    void totalsAreStillThereWhenAskedFor() {
        AuthenticatedUser fresh = new AuthenticatedUser(UUID.randomUUID(), "fresh@test.local", Role.CUSTOMER);
        for (int i = 0; i < 3; i++) {
            tickets.create(fresh, new CreateTicketRequest("Subject " + i, "Question " + i, null));
        }
        TicketPage page = tickets.list(fresh, null, false, PageRequest.of(0, 2, Sort.by("createdAt")), true);
        assertThat(page.page().totalElements()).isEqualTo(3);
        assertThat(page.page().totalPages()).isEqualTo(2);
        assertThat(page.page().hasNext()).isTrue();
    }
}
