\pset pager off
\echo '== Q1 staff ticket list, newest first (page 1) =='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT * FROM tickets ORDER BY created_at DESC LIMIT 20;
\echo '== Q2 agent queue: assigned to me, waiting on agent, newest first =='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT * FROM tickets WHERE assigned_agent_id = '00000000-0000-0000-0000-000000000003'
  AND status = 'WAITING_ON_AGENT' ORDER BY created_at DESC LIMIT 20;
\echo '== Q3 analytics summary, last 30 days =='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
WITH window_tickets AS (
    SELECT t.id, t.status, t.created_at, t.first_response_at FROM tickets t WHERE t.created_at >= now() - interval '30 days'
), replies AS (
    SELECT c.ticket_id, min(m.created_at) FILTER (WHERE m.sender_type IN ('AI', 'AGENT')) AS first_reply_at,
           bool_or(m.sender_type = 'AGENT') AS human_wrote
    FROM conversations c JOIN messages m ON m.conversation_id = c.id
    WHERE c.ticket_id IN (SELECT id FROM window_tickets) GROUP BY c.ticket_id
)
SELECT count(*), count(*) FILTER (WHERE w.status IN ('RESOLVED','CLOSED') AND NOT coalesce(r.human_wrote, false)),
       percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM r.first_reply_at - w.created_at))
FROM window_tickets w LEFT JOIN replies r ON r.ticket_id = w.id;
