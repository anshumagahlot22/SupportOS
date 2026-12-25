export type Role = 'CUSTOMER' | 'AGENT' | 'ADMIN';

export interface User {
  id: string;
  email: string;
  fullName: string;
  role: Role;
}

export interface AuthResponse {
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
  user: User;
}

export type TicketStatus =
  | 'OPEN'
  | 'AI_HANDLING'
  | 'WAITING_ON_AGENT'
  | 'WAITING_ON_CUSTOMER'
  | 'RESOLVED'
  | 'CLOSED';

export type Priority = 'LOW' | 'MEDIUM' | 'HIGH' | 'URGENT';

export interface Ticket {
  id: string;
  customerId: string;
  subject: string;
  status: TicketStatus;
  priority: Priority;
  assignedAgentId: string | null;
  createdAt: string;
  updatedAt: string;
  firstResponseAt: string | null;
  resolvedAt: string | null;
}

export interface Page<T> {
  content: T[];
  page: { size: number; number: number; hasNext?: boolean; totalElements?: number; totalPages?: number };
}

export interface Conversation {
  id: string;
  ticketId: string;
  status: 'ACTIVE' | 'ENDED';
  startedAt: string;
}

export type SenderType = 'CUSTOMER' | 'AGENT' | 'AI' | 'SYSTEM';

export interface ChatMessage {
  id: string;
  conversationId: string;
  senderType: SenderType;
  senderId: string | null;
  content: string;
  createdAt: string;
}

/** Live status from the AI assistant on /topic/conversations/{id}/ai. */
export interface AiStatus {
  type: 'THINKING' | 'HANDOVER' | 'UNAVAILABLE';
  detail: string | null;
}

export interface SlaStatus {
  firstResponseDueAt: string | null;
  resolutionDueAt: string | null;
  breaches: { kind: 'FIRST_RESPONSE' | 'RESOLUTION'; dueAt: string; breachedAt: string }[];
}

export interface Approval {
  id: string;
  conversationId: string; // "{customerId}:{conversationId}"
  customerId: string;
  orderNumber: string;
  amount: string;
  reason: string;
  status: string;
  requestedAt: string;
}

export interface ApprovalDecision {
  approval: Approval;
  customerReply: string;
}

/** Same rules as TicketStatus.allowedNext() in ticket-service; the server still checks them. */
export const NEXT_STATUSES: Record<TicketStatus, TicketStatus[]> = {
  OPEN: ['AI_HANDLING', 'WAITING_ON_AGENT', 'RESOLVED', 'CLOSED'],
  AI_HANDLING: ['WAITING_ON_AGENT', 'WAITING_ON_CUSTOMER', 'RESOLVED'],
  WAITING_ON_AGENT: ['WAITING_ON_CUSTOMER', 'RESOLVED'],
  WAITING_ON_CUSTOMER: ['WAITING_ON_AGENT', 'AI_HANDLING', 'RESOLVED', 'CLOSED'],
  RESOLVED: ['CLOSED', 'WAITING_ON_AGENT'],
  CLOSED: [],
};

export const STATUS_LABELS: Record<TicketStatus, string> = {
  OPEN: 'Open',
  AI_HANDLING: 'With AI',
  WAITING_ON_AGENT: 'Needs agent',
  WAITING_ON_CUSTOMER: 'Waiting on customer',
  RESOLVED: 'Resolved',
  CLOSED: 'Closed',
};

export interface KbDocument {
  id: string;
  title: string;
  source: string;
  version: number;
  chunkCount: number;
  updatedAt: string;
}

export interface StaffUser {
  id: string;
  email: string;
  fullName: string;
  role: Role;
  enabled: boolean;
  createdAt: string;
}

export interface AuditEntry {
  id: number;
  occurredAt: string;
  actorId: string | null;
  actorRole: string | null;
  action: string;
  target: string;
  outcome: string;
  errorCode: string | null;
  durationMs: number;
}

export interface Suggestion {
  suggestion: string;
  citations: { marker: number; title: string; heading: string | null }[];
  mode: 'generated' | 'extractive' | 'holding';
}

export interface KnowledgeGap {
  question: string;
  times: number;
  handovers: number;
  thumbsDown: number;
  lastAsked: string;
  closestSection: string | null;
}

export interface AnalyticsSummary {
  days: number;
  tickets: number;
  resolved: number;
  autoResolved: number;
  autoResolutionPercent: number | null;
  medianFirstReplySeconds: number | null;
  medianFirstHumanResponseSeconds: number | null;
  openNow: number;
}

export interface AnswerStats {
  answers: number;
  answeredWithoutHuman: number;
  p95LatencyMs: number;
  helpfulVotes: number;
  votes: number;
}
