import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
  AuditEntry,
  KbDocument,
  Role,
  StaffUser,
  Suggestion,
  KnowledgeGap,
  AnalyticsSummary,
  AnswerStats,
  Approval,
  ApprovalDecision,
  ChatMessage,
  Conversation,
  Page,
  Priority,
  SlaStatus,
  Ticket,
  TicketStatus,
} from './models';

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);

  tickets(filter: { status?: TicketStatus | null; assignedToMe?: boolean } = {}): Observable<Ticket[]> {
    let params = new HttpParams().set('size', 50);
    if (filter.status) params = params.set('status', filter.status);
    if (filter.assignedToMe) params = params.set('assignedToMe', true);
    return this.http.get<Page<Ticket>>('/api/tickets', { params }).pipe(map((p) => p.content));
  }

  ticket(id: string): Observable<Ticket> {
    return this.http.get<Ticket>(`/api/tickets/${id}`);
  }

  openTicket(subject: string, message: string, priority: Priority): Observable<{ ticket: Ticket; conversationId: string }> {
    return this.http.post<{ ticket: Ticket; conversationId: string }>('/api/tickets', { subject, message, priority });
  }

  conversations(ticketId: string): Observable<Conversation[]> {
    return this.http.get<Conversation[]>(`/api/tickets/${ticketId}/conversations`);
  }

  /** The newest 200 messages, oldest first. Also used to catch up after a reconnect. */
  messages(conversationId: string): Observable<ChatMessage[]> {
    return this.http
      .get<Page<ChatMessage>>(`/api/conversations/${conversationId}/messages`, { params: { size: 200, latest: true } })
      .pipe(map((p) => p.content));
  }

  postMessage(conversationId: string, content: string): Observable<ChatMessage> {
    return this.http.post<ChatMessage>(`/api/conversations/${conversationId}/messages`, { content });
  }

  changeStatus(ticketId: string, status: TicketStatus): Observable<Ticket> {
    return this.http.patch<Ticket>(`/api/tickets/${ticketId}/status`, { status });
  }

  assign(ticketId: string, agentId: string): Observable<Ticket> {
    return this.http.patch<Ticket>(`/api/tickets/${ticketId}/assignee`, { agentId });
  }

  sla(ticketId: string): Observable<SlaStatus> {
    return this.http.get<SlaStatus>(`/api/tickets/${ticketId}/sla`);
  }

  approvals(): Observable<Approval[]> {
    return this.http.get<Approval[]>('/api/ai/agent/approvals');
  }

  decide(approvalId: string, approved: boolean, note: string | null): Observable<ApprovalDecision> {
    return this.http.post<ApprovalDecision>(`/api/ai/agent/approvals/${approvalId}`, { approved, note });
  }

  documents(): Observable<KbDocument[]> {
    return this.http.get<KbDocument[]>('/api/ai/kb/documents');
  }

  uploadDocument(file: File, title?: string): Observable<{ status: string; document: KbDocument }> {
    const form = new FormData();
    form.append('file', file);
    if (title) form.append('title', title);
    return this.http.post<{ status: string; document: KbDocument }>('/api/ai/kb/documents/upload', form);
  }

  deleteDocument(id: string): Observable<void> {
    return this.http.delete<void>(`/api/ai/kb/documents/${id}`);
  }

  staff(role?: Role): Observable<StaffUser[]> {
    const params = role ? new HttpParams().set('role', role).set('size', 100) : new HttpParams().set('size', 100);
    return this.http.get<Page<StaffUser>>('/api/admin/users', { params }).pipe(map((p) => p.content));
  }

  createStaff(fullName: string, email: string, password: string, role: Role): Observable<StaffUser> {
    return this.http.post<StaffUser>('/api/admin/users', { fullName, email, password, role });
  }

  auditLog(): Observable<AuditEntry[]> {
    return this.http.get<Page<AuditEntry>>('/api/tools/audit', { params: { size: 50 } }).pipe(map((p) => p.content));
  }

  suggestReply(messages: ChatMessage[]): Observable<Suggestion> {
    const recent = messages.slice(-20).map((m) => ({ senderType: m.senderType, content: m.content }));
    return this.http.post<Suggestion>('/api/ai/agent/suggest', { messages: recent });
  }

  sendFeedback(vote: { messageId: string; conversationId: string; helpful: boolean }): Observable<void> {
    return this.http.post<void>('/api/ai/feedback', vote);
  }

  knowledgeGaps(days = 30): Observable<KnowledgeGap[]> {
    return this.http.get<KnowledgeGap[]>('/api/ai/kb/gaps', { params: { days } });
  }

  analytics(days = 30): Observable<AnalyticsSummary> {
    return this.http.get<AnalyticsSummary>('/api/analytics/summary', { params: { days } });
  }

  answerStats(days = 30): Observable<AnswerStats> {
    return this.http.get<AnswerStats>('/api/ai/stats', { params: { days } });
  }
}
