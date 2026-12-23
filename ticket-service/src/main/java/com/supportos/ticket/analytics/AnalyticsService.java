package com.supportos.ticket.analytics;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Support metrics for the admin dashboard, computed in one SQL pass over the time window.
 *
 * <ul>
 *   <li>Auto-resolution rate: resolved or closed tickets where no human agent ever wrote.</li>
 *   <li>First reply: the first AI or agent message after the ticket opened (what the customer feels).</li>
 *   <li>First human response: {@code tickets.first_response_at}, the SLA clock.</li>
 * </ul>
 */
@Service
public class AnalyticsService {

    private static final String SUMMARY = """
            WITH window_tickets AS (
                SELECT t.id, t.status, t.created_at, t.first_response_at
                FROM tickets t
                WHERE t.created_at >= :since
            ), replies AS (
                SELECT c.ticket_id,
                       min(m.created_at) FILTER (WHERE m.sender_type IN ('AI', 'AGENT')) AS first_reply_at,
                       bool_or(m.sender_type = 'AGENT') AS human_wrote
                FROM conversations c
                JOIN messages m ON m.conversation_id = c.id
                WHERE c.ticket_id IN (SELECT id FROM window_tickets)
                GROUP BY c.ticket_id
            )
            SELECT count(*)                                                                  AS tickets,
                   count(*) FILTER (WHERE w.status IN ('RESOLVED', 'CLOSED'))                AS resolved,
                   count(*) FILTER (WHERE w.status IN ('RESOLVED', 'CLOSED')
                                      AND NOT coalesce(r.human_wrote, false))                AS auto_resolved,
                   percentile_cont(0.5) WITHIN GROUP (
                       ORDER BY extract(epoch FROM r.first_reply_at - w.created_at))         AS median_first_reply_s,
                   percentile_cont(0.5) WITHIN GROUP (
                       ORDER BY extract(epoch FROM w.first_response_at - w.created_at))      AS median_first_human_s,
                   count(*) FILTER (WHERE w.status NOT IN ('RESOLVED', 'CLOSED'))            AS open_now
            FROM window_tickets w
            LEFT JOIN replies r ON r.ticket_id = w.id
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock = Clock.systemUTC();

    public AnalyticsService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public AnalyticsSummary summary(int days) {
        Instant since = clock.instant().minus(Duration.ofDays(days));
        return jdbc.queryForObject(SUMMARY, new MapSqlParameterSource("since", Timestamp.from(since)), (rs, n) -> {
            long tickets = rs.getLong("tickets");
            long resolved = rs.getLong("resolved");
            long auto = rs.getLong("auto_resolved");
            return new AnalyticsSummary(days, tickets, resolved, auto,
                    resolved == 0 ? null : Math.round(1000.0 * auto / resolved) / 10.0,
                    seconds(rs.getObject("median_first_reply_s")),
                    seconds(rs.getObject("median_first_human_s")),
                    rs.getLong("open_now"));
        });
    }

    private static Long seconds(Object value) {
        return value == null ? null : Math.round(((Number) value).doubleValue());
    }

    public record AnalyticsSummary(int days, long tickets, long resolved, long autoResolved,
                                   Double autoResolutionPercent, Long medianFirstReplySeconds,
                                   Long medianFirstHumanResponseSeconds, long openNow) {
    }
}
