# SupportOS

AI-assisted customer support platform. Customers chat with a support widget, an AI agent answers from the knowledge base (RAG) and can take actions through audited tools, and human agents take over when the AI is unsure or a policy needs approval.

## Architecture

```
Angular (widget, agent console, admin)
              |
        gateway :8080   -- routing, edge JWT check, CORS, correlation id
         /          \
auth-service :8081   ticket-service :8082   (ai-service, FastAPI, coming next)
     |                     |
  auth_db              ticket_db            ai_db (pgvector)
         \_____ PostgreSQL _____/      Redis      Kafka (KRaft)
```

| Module | What it does |
|---|---|
| `common` | Shared contracts only: roles, JWT issue/verify, servlet JWT filter, error body |
| `auth-service` | Customer sign-up, staff accounts, login, rotating refresh tokens |
| `ticket-service` | Tickets with a status state machine, conversations and messages |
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
docker compose --profile app up -d --build   # gateway, auth-service, ticket-service
```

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

## Tests

```bash
mvn verify   # needs Docker for Testcontainers
```
