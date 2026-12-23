import { ChangeDetectionStrategy, Component, DestroyRef, inject, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DecimalPipe, DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { switchMap, timer } from 'rxjs';
import { ApiService } from '../../core/api.service';
import { Approval } from '../../core/models';

/** Refunds the AI agent asked a person to approve. Polled every 15 seconds. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-approvals-panel',
  imports: [DecimalPipe, DatePipe, FormsModule],
  templateUrl: './approvals-panel.component.html',
  styleUrl: './approvals-panel.component.scss',
})
export class ApprovalsPanelComponent {
  private readonly api = inject(ApiService);

  readonly approvals = signal<Approval[]>([]);
  readonly working = signal<string | null>(null);
  readonly message = signal<string | null>(null);
  readonly notes: Record<string, string> = {};
  /** Emits the ticket conversation id so the console can open it. */
  readonly openConversation = output<string>();

  constructor() {
    timer(0, 15000)
      .pipe(
        switchMap(() => this.api.approvals()),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe({ next: (a) => this.approvals.set(a), error: () => this.message.set('Could not load approvals.') });
  }

  conversationOf(a: Approval): string {
    // the agent keys conversations as "{customerId}:{conversationId}"
    return a.conversationId.split(':').pop() ?? a.conversationId;
  }

  decide(a: Approval, approved: boolean): void {
    this.working.set(a.id);
    this.message.set(null);
    this.api.decide(a.id, approved, this.notes[a.id]?.trim() || null).subscribe({
      next: (result) => {
        this.working.set(null);
        this.approvals.update((list) => list.filter((x) => x.id !== a.id));
        const conversation = this.conversationOf(a);
        // The agent's reply to the customer goes into the chat as this agent's message
        this.api.postMessage(conversation, result.customerReply).subscribe({ error: () => {} });
        this.message.set(
          result.approval.status === 'FAILED'
            ? `The refund for ${a.orderNumber} failed. Check the order and your refund limit.`
            : `${approved ? 'Approved' : 'Rejected'} ${a.orderNumber}. The customer has been told.`,
        );
      },
      error: (e) => {
        this.working.set(null);
        this.message.set(e?.status === 409 ? 'Someone else already decided this one.' : 'Could not save the decision.');
        if (e?.status === 409) this.approvals.update((list) => list.filter((x) => x.id !== a.id));
      },
    });
  }
}
