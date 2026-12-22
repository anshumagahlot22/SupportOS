import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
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

  messages(conversationId: string): Observable<ChatMessage[]> {
    return this.http
      .get<Page<ChatMessage>>(`/api/conversations/${conversationId}/messages`, { params: { size: 200 } })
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
}
