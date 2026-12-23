import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { Subscription } from 'rxjs';
import { ApiService } from '../core/api.service';
import { ChatSocketService } from '../core/chat-socket.service';
import { mergeMessages } from '../core/merge-messages';
import { AiStatus, ChatMessage, SenderType } from '../core/models';

const LABELS: Record<SenderType, string> = { CUSTOMER: 'Customer', AGENT: 'Support', AI: 'Assistant', SYSTEM: 'SupportOS' };

/** The live chat for one conversation, used by both the customer widget and the agent console. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-conversation',
  imports: [FormsModule, DatePipe],
  templateUrl: './conversation.component.html',
  styleUrl: './conversation.component.scss',
})
export class ConversationComponent {
  private readonly api = inject(ApiService);
  private readonly socket = inject(ChatSocketService);

  readonly conversationId = input.required<string>();
  readonly viewer = input<'customer' | 'agent'>('customer');
  readonly readOnly = input(false);

  readonly messages = signal<ChatMessage[]>([]);
  readonly ai = signal<AiStatus | null>(null);
  readonly draft = signal('');
  readonly sending = signal(false);
  readonly error = signal<string | null>(null);
  readonly suggesting = signal(false);
  /** Where the suggested draft's facts came from, shown under the composer for the agent. */
  readonly suggestionSources = signal<string[]>([]);
  /** Customer's thumbs on AI messages, by message id (true = helpful). */
  readonly votes = signal<Record<string, boolean>>({});
  readonly thinking = computed(() => this.ai()?.type === 'THINKING');
  readonly handedOver = computed(() => {
    const type = this.ai()?.type;
    return type === 'HANDOVER' || type === 'UNAVAILABLE';
  });

  private readonly list = viewChild<ElementRef<HTMLElement>>('list');
  private wasConnected = false;

  constructor() {
    effect((onCleanup) => {
      const id = this.conversationId();
      this.messages.set([]);
      this.ai.set(null);
      this.load(id);
      const subs = new Subscription();
      subs.add(this.socket.messages(id).subscribe((m) => this.add([m])));
      subs.add(
        this.socket.aiStatus(id).subscribe((status) => {
          this.ai.set(status);
        }),
      );
      onCleanup(() => subs.unsubscribe());
    });
    // After the socket drops and comes back, fetch again: messages sent meanwhile were never pushed
    effect(() => {
      const connected = this.socket.connected();
      if (connected && this.wasConnected === false && this.messages().length > 0) {
        this.load(this.conversationId());
      }
      this.wasConnected = connected;
    });
  }

  label(m: ChatMessage): string {
    if ((this.viewer() === 'customer' && m.senderType === 'CUSTOMER') || (this.viewer() === 'agent' && m.senderType === 'AGENT')) {
      return 'You';
    }
    return LABELS[m.senderType];
  }

  mine(m: ChatMessage): boolean {
    return this.viewer() === 'customer' ? m.senderType === 'CUSTOMER' : m.senderType === 'AGENT';
  }

  send(): void {
    const text = this.draft().trim();
    if (!text || this.sending()) return;
    this.sending.set(true);
    this.error.set(null);
    this.api.postMessage(this.conversationId(), text).subscribe({
      next: (m) => {
        this.add([m]);
        this.draft.set('');
        this.suggestionSources.set([]);
        this.sending.set(false);
      },
      error: (e) => {
        this.error.set(e?.error?.message ?? 'Message not sent. Try again.');
        this.sending.set(false);
      },
    });
  }

  /** Customer: thumbs up or down on an AI answer. The question sent along is the customer's last message before it. */
  vote(message: ChatMessage, helpful: boolean): void {
    const all = this.messages();
    const index = all.findIndex((m) => m.id === message.id);
    const question = all.slice(0, index).reverse().find((m) => m.senderType === 'CUSTOMER')?.content;
    if (!question) return;
    const previous = this.votes()[message.id];
    this.votes.update((v) => ({ ...v, [message.id]: helpful }));
    this.api
      .sendFeedback({ messageId: message.id, conversationId: this.conversationId(), question, answer: message.content, helpful })
      .subscribe({
        error: () => {
          this.votes.update((v) => {
            const next = { ...v };
            if (previous === undefined) delete next[message.id];
            else next[message.id] = previous;
            return next;
          });
          this.error.set('Your feedback did not go through. Please try again.');
        },
      });
  }

  /** Agent console: fill the composer with an AI draft, without its [n] markers, to edit and send. */
  suggest(): void {
    if (this.suggesting()) return;
    this.suggesting.set(true);
    this.error.set(null);
    this.api.suggestReply(this.messages()).subscribe({
      next: (s) => {
        this.suggesting.set(false);
        this.draft.set(s.suggestion.replace(/\s?\[\d+\]/g, '').trim());
        this.suggestionSources.set(s.citations.map((c) => (c.heading ? `${c.heading}` : c.title)));
      },
      error: () => {
        this.suggesting.set(false);
        this.error.set('No suggestion right now. Try again or write your own reply.');
      },
    });
  }

  private load(id: string): void {
    this.api.messages(id).subscribe({
      next: (ms) => this.add(ms),
      error: () => this.error.set('Could not load the conversation.'),
    });
  }

  private add(incoming: ChatMessage[]): void {
    this.messages.update((current) => mergeMessages(current, incoming));
    if (incoming.some((m) => m.senderType === 'AI' || m.senderType === 'SYSTEM')) {
      // the reply has landed; keep a handover notice, drop the typing indicator
      this.ai.update((s) => (s?.type === 'THINKING' ? null : s));
    }
    queueMicrotask(() => {
      const el = this.list()?.nativeElement;
      if (el) el.scrollTop = el.scrollHeight;
    });
  }
}
