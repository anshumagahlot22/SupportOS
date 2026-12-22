# SupportOS frontend

Angular app with two screens:

- `/chat`: the customer support widget (their requests, live chat with the AI assistant, handover notice)
- `/console`: the agent console (ticket queue, live chat, status and assignment, SLA times, refund approvals)

```bash
npm install
npm start          # http://localhost:4200, proxies /api and /ws to the gateway on :8080
npm test           # unit tests (Vitest)
npm run build
```
