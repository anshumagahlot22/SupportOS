// k6 load test through the gateway.   k6 run -e ADMIN_EMAIL=... -e ADMIN_PASSWORD=... e2e/load.js
// Three groups of virtual users: customers opening tickets and chatting, staff paging the ticket
// list, and customers asking FAQ questions of the AI. BASE_URL defaults to the gateway on :8080.
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const JSON_HEADERS = { 'Content-Type': 'application/json' };
const QUESTIONS = [
  'How many days do I have to return earbuds?', 'Is delivery free?', 'When will my UPI refund arrive?',
  'Is there a fee for cash on delivery?', 'Does wallet cashback expire?', 'What are your phone support hours?',
];

export const options = {
  scenarios: {
    customers: { executor: 'constant-vus', vus: 20, duration: __ENV.DURATION || '60s', exec: 'customer' },
    staff: { executor: 'constant-vus', vus: 5, duration: __ENV.DURATION || '60s', exec: 'staff' },
    faq: { executor: 'constant-vus', vus: 10, duration: __ENV.DURATION || '60s', exec: 'faq' },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:open-ticket}': ['p(95)<500'],
    'http_req_duration{name:my-tickets}': ['p(95)<300'],
    'http_req_duration{name:post-message}': ['p(95)<500'],
    'http_req_duration{name:messages}': ['p(95)<300'],
    'http_req_duration{name:staff-list}': ['p(95)<300'],
    'http_req_duration{name:faq-answer}': ['p(95)<1000'],
  },
};

function post(path, body, token, name) {
  return http.post(`${BASE}${path}`, JSON.stringify(body), {
    headers: { ...JSON_HEADERS, Authorization: `Bearer ${token}` }, tags: { name },
  });
}

export function setup() {
  const admin = http.post(`${BASE}/api/auth/login`, JSON.stringify({ email: __ENV.ADMIN_EMAIL, password: __ENV.ADMIN_PASSWORD }),
    { headers: JSON_HEADERS }).json();
  const run = Date.now();
  const customers = [];
  for (let i = 0; i < 20; i++) {
    const r = http.post(`${BASE}/api/auth/register`, JSON.stringify({ fullName: `Load ${i}`, email: `load-${run}-${i}@example.com`, password: 'load-pass-1' }),
      { headers: JSON_HEADERS });
    customers.push(r.json('accessToken'));
  }
  return { adminToken: admin.accessToken, customers };
}

export function customer(data) {
  const token = data.customers[(__VU - 1) % data.customers.length];
  const auth = { headers: { Authorization: `Bearer ${token}` } };
  const created = post('/api/tickets', { subject: 'Where is my order?', message: 'My order is late, what happens now?' }, token, 'open-ticket');
  check(created, { 'ticket opened': (r) => r.status === 201 });
  const conversationId = created.json('conversationId');
  check(http.get(`${BASE}/api/tickets?size=20`, { ...auth, tags: { name: 'my-tickets' } }), { 'my tickets': (r) => r.status === 200 });
  check(post(`/api/conversations/${conversationId}/messages`, { content: 'Any update please?' }, token, 'post-message'),
    { 'message posted': (r) => r.status === 201 });
  check(http.get(`${BASE}/api/conversations/${conversationId}/messages`, { ...auth, tags: { name: 'messages' } }),
    { 'messages read': (r) => r.status === 200 });
  sleep(1);
}

export function staff(data) {
  const auth = { headers: { Authorization: `Bearer ${data.adminToken}` }, tags: { name: 'staff-list' } };
  check(http.get(`${BASE}/api/tickets?size=20`, auth), { 'staff list': (r) => r.status === 200 });
  check(http.get(`${BASE}/api/tickets?size=20&status=WAITING_ON_AGENT`, auth), { 'staff filtered': (r) => r.status === 200 });
  sleep(0.5);
}

export function faq(data) {
  const token = data.customers[(__VU - 1) % data.customers.length];
  const r = post('/api/ai/answer', { question: QUESTIONS[(__ITER + __VU) % QUESTIONS.length] }, token, 'faq-answer');
  check(r, { 'answered': (res) => res.status === 200 });
  sleep(0.5);
}
