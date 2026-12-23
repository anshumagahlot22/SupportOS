import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ApiService } from '../../core/api.service';
import { AuthService } from '../../core/auth.service';
import { NEXT_STATUSES, STATUS_LABELS, SlaStatus, Ticket, TicketStatus } from '../../core/models';
import { dueLabel } from '../../core/time';
import { ConversationComponent } from '../../shared/conversation.component';
import { ApprovalsPanelComponent } from './approvals-panel.component';

/** Agent console: ticket queue, the selected ticket's chat and controls, and refund approvals. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-console-page',
  imports: [DatePipe, FormsModule, ConversationComponent, ApprovalsPanelComponent],
  templateUrl: './console-page.component.html',
  styleUrl: './console-page.component.scss',
})
export class ConsolePageComponent implements OnInit {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);

  readonly labels = STATUS_LABELS;
  readonly statuses = Object.keys(STATUS_LABELS) as TicketStatus[];
  readonly dueLabel = dueLabel;
  readonly tickets = signal<Ticket[]>([]);
  readonly selected = signal<Ticket | null>(null);
  readonly conversationId = signal<string | null>(null);
  readonly sla = signal<SlaStatus | null>(null);
  readonly error = signal<string | null>(null);
  readonly next = computed(() => {
    const t = this.selected();
    return t ? NEXT_STATUSES[t.status] : [];
  });
  readonly mine = computed(() => this.selected()?.assignedAgentId === this.auth.user()?.id);
  statusFilter: TicketStatus | '' = '';
  assignedToMe = false;

  ngOnInit(): void {
    this.refresh();
  }

  refresh(): void {
    this.api.tickets({ status: this.statusFilter || null, assignedToMe: this.assignedToMe }).subscribe({
      next: (ts) => this.tickets.set(ts),
      error: () => this.error.set('Could not load tickets.'),
    });
  }

  open(ticket: Ticket): void {
    this.selected.set(ticket);
    this.error.set(null);
    this.sla.set(null);
    this.api.sla(ticket.id).subscribe({ next: (s) => this.sla.set(s), error: () => {} });
    this.api.conversations(ticket.id).subscribe((cs) => {
      const active = cs.find((c) => c.status === 'ACTIVE') ?? cs[cs.length - 1];
      this.conversationId.set(active?.id ?? null);
    });
  }

  /** From an approval: show its chat even if the ticket isn't in the current filter. */
  openConversation(conversationId: string): void {
    this.selected.set(null);
    this.sla.set(null);
    this.conversationId.set(conversationId);
  }

  setStatus(status: TicketStatus): void {
    const t = this.selected();
    if (!t) return;
    this.api.changeStatus(t.id, status).subscribe({
      next: (updated) => this.replace(updated),
      error: (e) => this.error.set(e?.error?.message ?? 'Status not changed.'),
    });
  }

  assignToMe(): void {
    const t = this.selected();
    const me = this.auth.user();
    if (!t || !me) return;
    this.api.assign(t.id, me.id).subscribe({
      next: (updated) => this.replace(updated),
      error: (e) => this.error.set(e?.error?.message ?? 'Could not assign the ticket.'),
    });
  }

  private replace(updated: Ticket): void {
    this.selected.set(updated);
    this.tickets.update((ts) => ts.map((t) => (t.id === updated.id ? updated : t)));
  }
}
