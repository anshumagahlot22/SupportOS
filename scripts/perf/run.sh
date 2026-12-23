#!/usr/bin/env bash
# Seeds a throwaway ticket_perf database and prints query plans before and after the Day 8 indexes.
#   scripts/perf/run.sh            (needs the compose postgres running)
set -euo pipefail
cd "$(dirname "$0")/../.."
set -a; . ./.env; set +a
PSQL=(docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER")
"${PSQL[@]}" -d postgres -c "DROP DATABASE IF EXISTS ticket_perf" -c "CREATE DATABASE ticket_perf" >/dev/null
for f in ticket-service/src/main/resources/db/migration/V[1-4]__*.sql; do "${PSQL[@]}" -d ticket_perf -q < "$f"; done
"${PSQL[@]}" -d ticket_perf -q < scripts/perf/seed.sql
"${PSQL[@]}" -d ticket_perf < scripts/perf/queries.sql >/dev/null  # warm the cache so both runs compare fairly
echo "########## BEFORE"; "${PSQL[@]}" -d ticket_perf < scripts/perf/queries.sql
"${PSQL[@]}" -d ticket_perf -q < ticket-service/src/main/resources/db/migration/V5__query_indexes.sql
"${PSQL[@]}" -d ticket_perf -c "ANALYZE" >/dev/null
"${PSQL[@]}" -d ticket_perf < scripts/perf/queries.sql >/dev/null
echo "########## AFTER"; "${PSQL[@]}" -d ticket_perf < scripts/perf/queries.sql
