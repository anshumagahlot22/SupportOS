-- Perf data for ticket_perf: 200k tickets over 180 days, a conversation each, 4 messages each.
-- 50 agents; about a third of tickets assigned. Run after the Flyway migrations.
INSERT INTO tickets (id, customer_id, subject, status, priority, assigned_agent_id, created_at, updated_at,
                     first_response_at, resolved_at)
SELECT gen_random_uuid(), gen_random_uuid(), 'Ticket ' || g,
       (ARRAY['OPEN','AI_HANDLING','WAITING_ON_AGENT','WAITING_ON_CUSTOMER','RESOLVED','CLOSED'])[1 + (g / 7) % 6],
       (ARRAY['LOW','MEDIUM','HIGH','URGENT'])[1 + g % 4],
       CASE WHEN g % 3 = 0 THEN ('00000000-0000-0000-0000-' || lpad((g % 50)::text, 12, '0'))::uuid END,
       now() - (g * interval '78 seconds'), now() - (g * interval '78 seconds'),
       CASE WHEN g % 2 = 0 THEN now() - (g * interval '78 seconds') + interval '7 minutes' END,
       NULL
FROM generate_series(1, 200000) g;

INSERT INTO conversations (id, ticket_id, status, started_at)
SELECT gen_random_uuid(), id, 'ACTIVE', created_at FROM tickets;

INSERT INTO messages (id, conversation_id, sender_type, sender_id, content, created_at)
SELECT gen_random_uuid(), c.id,
       (ARRAY['CUSTOMER','AI','CUSTOMER','AGENT'])[k], NULL, 'message ' || k, c.started_at + k * interval '40 seconds'
FROM conversations c CROSS JOIN generate_series(1, 4) k
WHERE k < 4 OR hashtext(c.id::text) % 2 = 0;

ANALYZE;
