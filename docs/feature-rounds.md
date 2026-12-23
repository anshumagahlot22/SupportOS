# Feature rounds (Day 8)

Each round: about 30 minutes looking for gaps, then one feature and one optimisation, measured before and after.
Numbers were measured on a laptop-class sandbox with the hashing embedder and no reachable Groq or Ollama,
so LLM time is simulated with `LLM_PROVIDER=fake FAKE_LLM_DELAY_MS=600`. Treat them as relative, not absolute.

## Round 1: user experience

**Found**
- Agents type every reply from scratch, even when the answer is a policy sentence the knowledge base already has.
- Every FAQ answer runs search, re-rank and an LLM call, even for the tenth customer asking "Is delivery free?".

**Built**
- `POST /api/ai/agent/suggest` and a **Suggest a reply** button in the agent console. The draft is grounded in the
  knowledge base, cites its sources (shown as "Based on: …"), never promises refunds, and goes into the composer for the
  agent to edit and send. Without an LLM it falls back to the best matching sentence, or a holding reply.
- Redis semantic cache (redisvl, vector search) in front of `/api/ai/answer`. Only confident, cited answers are stored;
  near-duplicate questions (cosine distance under 0.08) are served from it; the cache is cleared whenever a document is
  added, changed or removed, so a cached answer never outlives the text it cites. 24 h TTL.
- Fixed citation coverage when a model writes the marker after the full stop ("… delivery. [1]").

**Before → after** (`scripts/bench_answers.py`, 20 eval questions, each asked twice)

| | p50 | p95 | cache hits |
|---|---|---|---|
| Second ask, cache off | 608 ms | 610 ms | 0/20 |
| Second ask, cache on | **6 ms** | 611 ms | 13/20 |

The 7 misses are the 2 off-topic questions and 5 answers below the confidence bar, which are deliberately not cached.

## Round 2: AI quality

**Found** (`scripts/eval_rag.py`, 18 in-scope + 2 off-topic questions, LLM off so the run is repeatable)
- Retrieval was fine (hit@1 16/18, hit@3 18/18), but the answer shown when the LLM is down was only 8/20 correct.
  It always quoted the first sentence of the top section, so "How many days do I have to return earbuds?" got the
  general 10-day rule instead of the 7-day rule for electronics.
- Nothing recorded which questions the knowledge base fails on.

**Built**
- Offline answer picks the sentence that best covers the question (question words weighted by rarity, times source
  relevance, filler words like "how long" ignored), and adds the next best sentence from the same section when it covers
  more of the question.
- Answer log, customer 👍/👎 on AI messages (`POST /api/ai/feedback`, one vote per person per message), and a
  **Knowledge gaps** admin tab (`GET /api/ai/kb/gaps`): questions handed to a person or voted down, grouped, most
  frequent first.
- Used the gaps to fix the docs: clothes weren't named in the return window and "late" orders weren't covered.

**Before → after**

| | hit@1 | hit@3 | correct |
|---|---|---|---|
| Day 7 | 16/18 | 18/18 | 8/20 |
| Best-sentence fallback | 16/18 | 18/18 | 18/20 |
| + knowledge-base fixes from the gap report | 17/18 | 18/18 | **20/20** |

Chunk size and re-ranking (same eval):

| chunk size | re-ranker | hit@1 | correct |
|---|---|---|---|
| 200 | lexical | 16/18 | 16/20 |
| 400 | lexical | 16/18 | 17/20 |
| **800** (kept) | lexical | 16/18 | 18/20 |
| 800 | none | 12/18 | 15/20 (and answers the off-topic questions) |

Chunks never cross a heading and every section is under 800 characters, so 800 keeps one section per chunk;
smaller chunks split a rule from its exception. The re-ranker is worth +4 hit@1 and is what refuses off-topic questions.
The eval set was also used for tuning, so these numbers are optimistic; new questions should be added before trusting them.
A smaller intent model (Groq `llama-3.1-8b-instant`) is a config change, but could not be measured here without Groq.

## Round 3: performance and scale

**Found**
- With 200k tickets, the staff ticket list (no status filter, newest first) did a parallel sequential scan: 22 ms.
- The agent queue ("assigned to me" + status) used the status index and filtered rows.
- k6 with 35 virtual users: ticket and chat calls were fine, but **FAQ answers had p95 7.25 s**. Every customer
  message also starts an AI reply over SSE, and those held all 40 threads per worker, so FAQ requests queued.
- Initial JS bundle 318 kB (86 kB gzipped), including the STOMP client that the login page never uses.
- No dashboard for auto-resolution rate, first-response time or satisfaction.

**Built**
- Admin **Analytics** tab: auto-resolution rate (resolved with no human message), median first reply (AI or agent),
  median first human response, open tickets, satisfaction from thumbs, AI answers without handover, AI p95 latency.
  `GET /api/analytics/summary` in ticket-service, `GET /api/ai/stats` in the AI service.
- `V5__query_indexes.sql`: `(created_at DESC)` and `(assigned_agent_id, status, created_at DESC)`; plans compared
  with `scripts/perf/run.sh`.
- AI service thread pool raised to 200 per worker (`WORKER_THREADS`), DB pool configurable (`DB_POOL_MAX`).
- STOMP client loaded with a dynamic import on first chat; OnPush change detection in every component.
- Already in place from Day 2: Kafka events are keyed by ticket id (6 partitions), so one ticket's events stay in order.

**Before → after**

| | before | after |
|---|---|---|
| Staff ticket list, 200k tickets (EXPLAIN ANALYZE) | 22.5 ms, seq scan | **0.05 ms**, index scan |
| Agent queue, 200k tickets | 1.85 ms | **0.13 ms** |
| Analytics summary, 200k tickets | 516 ms | 491 ms (dominated by the messages join; fine for an admin page) |
| k6 FAQ answer p95 / median | 7.25 s / 1.09 s | **1.99 s / 0.62 s** |
| k6 iterations per second | 23 | 30 |
| k6 ticket and chat endpoints p95 | 50–102 ms | 33–75 ms |
| Initial bundle (raw / gzipped) | 318 kB / 86.1 kB | **298 kB / 81.6 kB** |

Still open: AI chat replies and FAQ answers share one process; a separate worker pool or a queue for chat replies
would isolate them. Spring's page count query scans the whole ticket table on every list call.
