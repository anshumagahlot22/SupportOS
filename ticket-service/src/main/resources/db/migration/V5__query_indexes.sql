-- Day 8 performance round. Plans before and after: scripts/perf/run.sh (200k tickets).

-- Staff ticket list with no status filter sorts by created_at; the (status, created_at) index can't serve it.
CREATE INDEX idx_tickets_created ON tickets (created_at DESC);

-- "Assigned to me" with a status filter, newest first, answered from the index alone.
CREATE INDEX idx_tickets_assignee_status_created ON tickets (assigned_agent_id, status, created_at DESC)
    WHERE assigned_agent_id IS NOT NULL;
DROP INDEX idx_tickets_assignee;
