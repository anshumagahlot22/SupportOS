import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { ApiService } from '../../core/api.service';
import { Priority, STATUS_LABELS, Ticket } from '../../core/models';
import { ConversationComponent } from '../../shared/conversation.component';

/** Customer support widget: their requests on the left, the live chat on the right. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-chat-page',
  imports: [FormsModule, DatePipe, ConversationComponent],
  templateUrl: './chat-page.component.html',
  styleUrl: './chat-page.component.scss',
})
export class ChatPageComponent implements OnInit {
  private readonly api = inject(ApiService);

  readonly labels = STATUS_LABELS;
  readonly tickets = signal<Ticket[]>([]);
  readonly selected = signal<Ticket | null>(null);
  readonly conversationId = signal<string | null>(null);
  readonly composing = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  subject = '';
  message = '';
  priority: Priority = 'MEDIUM';

  ngOnInit(): void {
    this.refresh();
  }

  refresh(): void {
    this.api.tickets().subscribe((ts) => {
      this.tickets.set(ts);
      if (!this.selected() && ts.length) this.open(ts[0]);
      if (!ts.length) this.composing.set(true);
    });
  }

  open(ticket: Ticket): void {
    this.selected.set(ticket);
    this.composing.set(false);
    this.api.conversations(ticket.id).subscribe((cs) => {
      const active = cs.find((c) => c.status === 'ACTIVE') ?? cs[cs.length - 1];
      this.conversationId.set(active?.id ?? null);
    });
  }

  startNew(): void {
    this.composing.set(true);
    this.selected.set(null);
    this.conversationId.set(null);
  }

  create(): void {
    if (!this.subject.trim() || !this.message.trim()) {
      this.error.set('Add a short subject and your question.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.api.openTicket(this.subject.trim(), this.message.trim(), this.priority).subscribe({
      next: ({ ticket, conversationId }) => {
        this.busy.set(false);
        this.subject = '';
        this.message = '';
        this.tickets.update((ts) => [ticket, ...ts]);
        this.selected.set(ticket);
        this.composing.set(false);
        this.conversationId.set(conversationId);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(e?.error?.message ?? 'Could not send your request. Try again.');
      },
    });
  }
}
