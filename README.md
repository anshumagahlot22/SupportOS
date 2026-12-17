# SupportOS

AI-assisted customer support platform. Customers chat with a support widget, an AI agent answers from the knowledge base (RAG) and can take actions through audited tools, and human agents take over when the AI is unsure or a policy needs approval.

## Stack

- **Backend:** Java 21, Spring Boot, Spring Cloud Gateway, Maven multi-module
- **Data and messaging:** PostgreSQL (with pgvector), Redis, Kafka
- **AI service:** Python, FastAPI, LangGraph, Groq (OpenAI-compatible API) with Ollama as a local fallback
- **Frontend:** Angular

Work in progress. Setup instructions follow as the services land.
