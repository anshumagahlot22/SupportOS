// End-to-end smoke test against a running SupportOS (all services behind the gateway).
//   cd e2e && npm install && ADMIN_EMAIL=... ADMIN_PASSWORD=... node smoke.mjs
// BASE_URL defaults to http://localhost:8080. Exits 1 if any check fails.
import { readFileSync } from 'node:fs';
import { Client } from '@stomp/stompjs';

const BASE = process.env.BASE_URL ?? 'http://localhost:8080';
const WS = BASE.replace(/^http/, 'ws') + '/ws';
const { ADMIN_EMAIL, ADMIN_PASSWORD } = process.env;
if (!ADMIN_EMAIL || !ADMIN_PASSWORD) {
  console.error('Set ADMIN_EMAIL and ADMIN_PASSWORD (the first admin from .env).');
  process.exit(2);
}

const results = [];
const run = Date.now().toString(36);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function check(name, fn) {
  const started = Date.now();
  try {
    const detail = await fn();
    results.push({ name, ok: true, ms: Date.now() - started, detail: detail ?? '' });
  } catch (e) {
    results.push({ name, ok: false, ms: Date.now() - started, detail: e.message });
  }
}

function expect(cond, message) {
  if (!cond) throw new Error(message);
}

async function call(method, path, { token, body, form } = {}) {
  const headers = token ? { Authorization: `Bearer ${token}` } : {};
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(BASE + path, { method, headers, body: form ?? (body ? JSON.stringify(body) : undefined) });
  const text = await r.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = text; }
  return { status: r.status, body: json };
}

/** Opens a STOMP connection as a user; resolves with helpers, or rejects with the broker's error. */
function connect(token) {
  return new Promise((resolve, reject) => {
    const client = new Client({ brokerURL: WS, connectHeaders: { Authorization: `Bearer ${token}` }, reconnectDelay: 0 });
    client.onConnect = () => resolve(client);
    client.onStompError = (f) => reject(new Error(f.headers.message));
    client.onWebSocketError = () => reject(new Error('WebSocket connection failed'));
    client.activate();
  });
}

/** Waits until a message matching `test` arrives on the conversation topic. */
function waitForMessage(client, conversationId, test, timeoutMs = 20000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => { sub.unsubscribe(); reject(new Error('no matching chat message in time')); }, timeoutMs);
    const sub = client.subscribe(`/topic/conversations/${conversationId}`, (frame) => {
      const m = JSON.parse(frame.body);
      if (test(m)) { clearTimeout(timer); sub.unsubscribe(); resolve(m); }
    });
  });
}

let admin, agent, customer, other, ticket, conversationId, socket, orderNumber;

await check('admin signs in', async () => {
  const r = await call('POST', '/api/auth/login', { body: { email: ADMIN_EMAIL, password: ADMIN_PASSWORD } });
  expect(r.status === 200, `login returned ${r.status}`);
  admin = r.body;
});

await check('admin creates an agent; customers register', async () => {
  const a = await call('POST', '/api/admin/users', { token: admin.accessToken,
    body: { fullName: 'Smoke Agent', email: `agent-${run}@example.com`, password: 'agent-pass-1', role: 'AGENT' } });
  expect(a.status === 201, `create agent returned ${a.status}`);
  agent = (await call('POST', '/api/auth/login', { body: { email: `agent-${run}@example.com`, password: 'agent-pass-1' } })).body;
  customer = (await call('POST', '/api/auth/register', { body: { fullName: 'Smoke Customer', email: `cust-${run}@example.com`, password: 'cust-pass-1' } })).body;
  other = (await call('POST', '/api/auth/register', { body: { fullName: 'Other Customer', email: `other-${run}@example.com`, password: 'other-pass-1' } })).body;
  expect(agent?.accessToken && customer?.accessToken && other?.accessToken, 'missing tokens');
});

await check('requests without a token are rejected at the gateway', async () => {
  const r = await call('GET', '/api/tickets');
  expect(r.status === 401, `got ${r.status}`);
});

await check('admin uploads the refund policy to the knowledge base', async () => {
  const content = readFileSync(new URL('../ai-service/data/kb/refunds-and-returns.md', import.meta.url), 'utf8');
  const r = await call('POST', '/api/ai/kb/documents', { token: admin.accessToken,
    body: { title: 'Refunds and returns', source: 'refunds-and-returns.md', content } });
  expect([200, 201].includes(r.status), `upload returned ${r.status}`);
  return `${r.body.status}, ${r.body.document.chunkCount} chunks`;
});

await check('admin seeds a delivered order for the customer', async () => {
  orderNumber = `ORD-${Math.floor(100000 + Math.random() * 899999)}`;
  const r = await call('POST', '/api/tools/orders', { token: admin.accessToken,
    body: { orderNumber, customerId: customer.user.id, itemSummary: 'Noise-cancelling headphones', amount: 3999.0, status: 'DELIVERED' } });
  expect(r.status === 201, `create order returned ${r.status}`);
  return orderNumber;
});

await check('customer opens a ticket and the AI answers in the live chat', async () => {
  const r = await call('POST', '/api/tickets', { token: customer.accessToken, body: { subject: 'Order status', message: 'Hello' } });
  expect(r.status === 201, `open ticket returned ${r.status}`);
  ticket = r.body.ticket;
  conversationId = r.body.conversationId;
  socket = await connect(customer.accessToken);
  const reply = waitForMessage(socket, conversationId, (m) => m.senderType === 'AI' && m.content.includes(orderNumber));
  await sleep(300);
  await call('POST', `/api/conversations/${conversationId}/messages`, { token: customer.accessToken, body: { content: `Where is ${orderNumber}?` } });
  const m = await reply;
  expect(/delivered/i.test(m.content), `unexpected reply: ${m.content}`);
  return m.content.slice(0, 60);
});

await check('policy question gets an answer from the knowledge base', async () => {
  const reply = waitForMessage(socket, conversationId, (m) => m.senderType === 'AI' || m.senderType === 'SYSTEM');
  await call('POST', `/api/conversations/${conversationId}/messages`, { token: customer.accessToken, body: { content: 'How many days do I have to return earbuds?' } });
  const m = await reply;
  expect(m.senderType === 'AI' && /\[1\]/.test(m.content), `no cited answer: ${m.content}`);
  return m.content.slice(0, 60);
});

await check('small refund is made by the AI agent', async () => {
  const reply = waitForMessage(socket, conversationId, (m) => m.senderType === 'AI' && /refund/i.test(m.content));
  await call('POST', `/api/conversations/${conversationId}/messages`, { token: customer.accessToken, body: { content: `Please refund ₹500 for ${orderNumber}, the left side is silent` } });
  const m = await reply;
  expect(m.content.startsWith('Done.'), `refund not made: ${m.content}`);
  return m.content.slice(0, 60);
});

let approvalId;
await check('large refund waits for a human, using the order from earlier in the chat', async () => {
  const reply = waitForMessage(socket, conversationId, (m) => m.senderType === 'AI' && /approval/i.test(m.content));
  await call('POST', `/api/conversations/${conversationId}/messages`, { token: customer.accessToken, body: { content: 'Please refund the rest of it' } });
  await reply;
  const list = await call('GET', '/api/ai/agent/approvals', { token: agent.accessToken });
  const mine = list.body.find((a) => a.conversationId.endsWith(conversationId));
  expect(mine && mine.amount === '3499.00', `approval not found or wrong amount: ${JSON.stringify(mine)}`);
  approvalId = mine.id;
  return `${mine.orderNumber} ₹${mine.amount}`;
});

await check('agent approves; the refund runs once', async () => {
  const r = await call('POST', `/api/ai/agent/approvals/${approvalId}`, { token: agent.accessToken, body: { approved: true } });
  expect(r.status === 200 && r.body.approval.status === 'EXECUTED', `decision returned ${r.status} ${r.body?.approval?.status}`);
  const again = await call('POST', `/api/ai/agent/approvals/${approvalId}`, { token: agent.accessToken, body: { approved: true } });
  expect(again.status === 409, `second approve returned ${again.status}`);
  const posted = await call('POST', `/api/conversations/${conversationId}/messages`, { token: agent.accessToken, body: { content: r.body.customerReply } });
  expect(posted.status === 201, `posting the reply returned ${posted.status}`);
});

await check('the tool audit log shows both refunds', async () => {
  const r = await call('GET', '/api/tools/audit?size=100', { token: admin.accessToken });
  const refunds = r.body.content.filter((e) => e.action === 'REFUND_CREATE' && e.target.includes(orderNumber) && e.outcome === 'SUCCESS');
  expect(refunds.length === 2, `found ${refunds.length} successful refunds`);
  return refunds.map((e) => e.actorRole).join(' + ');
});

await check('SLA timers started from the Kafka event', async () => {
  const r = await call('GET', `/api/tickets/${ticket.id}/sla`, { token: agent.accessToken });
  expect(r.status === 200 && r.body.firstResponseDueAt && r.body.resolutionDueAt, `sla: ${JSON.stringify(r.body)}`);
  return `first reply due ${r.body.firstResponseDueAt}`;
});

await check('another customer cannot see or listen to this ticket', async () => {
  const t = await call('GET', `/api/tickets/${ticket.id}`, { token: other.accessToken });
  expect(t.status === 404, `ticket read returned ${t.status}`);
  const tools = await call('GET', `/api/tools/orders/${orderNumber}`, { token: other.accessToken });
  expect(tools.status === 403, `tools call returned ${tools.status}`);
  const spy = await connect(other.accessToken);
  const refused = await new Promise((resolve) => {
    spy.onStompError = (f) => resolve(f.headers.message);
    spy.subscribe(`/topic/conversations/${conversationId}`, () => resolve('received a message'));
    setTimeout(() => resolve('no error'), 3000);
  });
  await spy.deactivate();
  expect(String(refused).startsWith('FORBIDDEN'), `subscribe was not refused: ${refused}`);
});

await socket?.deactivate();

const width = Math.max(...results.map((r) => r.name.length));
for (const r of results) {
  console.log(`${r.ok ? 'PASS' : 'FAIL'}  ${r.name.padEnd(width)}  ${String(r.ms).padStart(5)} ms  ${r.detail}`);
}
const failed = results.filter((r) => !r.ok).length;
console.log(`\n${results.length - failed}/${results.length} checks passed`);
process.exit(failed ? 1 : 0);
