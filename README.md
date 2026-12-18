# SupportOS

AI-assisted customer support platform. Customers chat with a support widget, an AI agent answers from the knowledge base (RAG) and can take actions through audited tools, and human agents take over when the AI is unsure or a policy needs approval.

## Architecture

```
Angular (widget, agent console, admin)
              |
        gateway :8080   -- routing, edge JWT check, CORS, correlation id
         /          \
auth-service :8081   ticket-service :8082   tools-api :8083   (ai-service, FastAPI, coming next)
     |                 |      |    \            |
  auth_db         ticket_db  Redis  Kafka     tools_db           ai_db (pgvector)
                  (outbox)   (SLA)  ticket.events (+ .DLT)
```

Live chat goes over STOMP on `/ws` through the gateway. Every ticket change is written to an outbox table in the same transaction and relayed to Kafka, keyed by ticket id.

| Module | What it does |
|---|---|
| `common` | Shared contracts only: roles, JWT issue/verify, servlet JWT filter, error body |
| `auth-service` | Customer sign-up, staff accounts, login, rotating refresh tokens |
| `ticket-service` | Tickets with a status state machine, conversations and messages, STOMP live chat, transactional outbox to Kafka, SLA timers |
| `tools-api` | Actions the AI agent can take (order lookup, refunds), with idempotency keys and an audit log |
| `gateway` | Spring Cloud Gateway: routes, rejects bad tokens at the edge, strips spoofed identity headers |

## Stack

- **Backend:** Java 21, Spring Boot 3.5, Spring Cloud Gateway, Spring Security, JPA, Flyway, Maven multi-module
- **Data and messaging:** PostgreSQL 16 with pgvector, Redis 7, Kafka 3.9 (KRaft)
- **AI service:** Python, FastAPI, LangGraph, Groq (OpenAI-compatible API) with Ollama as a local fallback
- **Frontend:** Angular
- **Tests:** JUnit 5, MockMvc, WebTestClient, Testcontainers

## Run locally

Prerequisites: Java 21, Maven 3.9, Docker.

```bash
cp .env.example .env          # then set JWT_SECRET, ADMIN_PASSWORD, POSTGRES_PASSWORD
docker compose up -d           # Postgres, Redis, Kafka
docker compose --profile app up -d --build   # gateway, auth-service, ticket-service, tools-api
```

If your Postgres volume was created before `tools-api` existed, create its database once: `docker compose exec postgres psql -U supportos -d postgres -c "CREATE DATABASE tools_db"` (or `docker compose down -v` to start fresh).

Or run the services from your IDE against the infrastructure containers (export the `.env` values first).

### LLM provider

Set `LLM_PROVIDER=groq` and `GROQ_API_KEY` in `.env` (free key from the Groq console), or `LLM_PROVIDER=ollama` to use a local Ollama model.

## Try it

```bash
# Register a customer
curl -s localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"priya@example.com","password":"Secret123!","fullName":"Priya Shah"}'

# Open a ticket (use the accessToken from the response)
curl -s localhost:8080/api/tickets -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"subject":"Refund not received","message":"I returned my shoes 10 days ago","priority":"HIGH"}'
```

## Live chat (STOMP)

Connect to `ws://localhost:8080/ws` and send the access token in the CONNECT frame header `Authorization: Bearer <token>`.

- Subscribe to `/topic/conversations/{conversationId}` (only the ticket owner and staff are allowed)
- Send to `/app/conversations/{conversationId}/send` with `{"content":"..."}`
- Errors come back on `/user/queue/errors`

Messages are broadcast only after the database transaction commits.

## Events and SLA

`ticket.events` (6 partitions, key = ticket id) carries `TICKET_CREATED`, `STATUS_CHANGED`, `MESSAGE_POSTED`, `AGENT_REPLIED` and `SLA_BREACHED`. Failed records are retried 3 times, then go to `ticket.events.DLT`. The SLA consumer is idempotent (`processed_events` table) and keeps due times in Redis sorted sets; a scanner records a breach only if the ticket still needs it.

| Priority | First response | Resolution |
|---|---|---|
| URGENT | 15 min | 4 h |
| HIGH | 1 h | 8 h |
| MEDIUM | 4 h | 24 h |
| LOW | 24 h | 72 h |

## Tools API

Refunds need an `Idempotency-Key` header. Same key and same body replays the first response (`Idempotent-Replayed: true`), same key with a different body returns 422. Agents can refund up to INR 5,000 per call. Every call is written to `tool_audit_log` with masked arguments.

```bash
curl -s localhost:8080/api/tools/orders/ORD-1001/refunds -H "Authorization: Bearer $AGENT_TOKEN" \
  -H 'Idempotency-Key: 7f9c2e' -H 'Content-Type: application/json' -d '{"amount":500.00,"reason":"Damaged item"}'
```

## API (so far)

| Method | Path | Who |
|---|---|---|
| POST | `/api/auth/register`, `/login`, `/refresh`, `/logout` | public |
| GET | `/api/auth/me` | any signed-in user |
| POST, GET | `/api/admin/users` | admin |
| POST | `/api/tickets` | customer |
| GET | `/api/tickets`, `/api/tickets/{id}`, `/api/tickets/{id}/conversations` | owner or staff |
| PATCH | `/api/tickets/{id}/status`, `/api/tickets/{id}/assignee` | agent, admin |
| GET, POST | `/api/conversations/{id}/messages` | owner or staff |
| GET | `/api/tickets/{id}/sla` | agent, admin |
| GET | `/api/tools/orders/{number}`, `/api/tools/customers/{id}/orders` | agent, admin |
| POST | `/api/tools/orders/{number}/refunds` | agent, admin |
| POST | `/api/tools/orders` | admin |
| GET | `/api/tools/audit` | admin |

## Tests

```bash
mvn verify   # needs Docker for Testcontainers
```
