import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiService } from '../../core/api.service';
import { AnalyticsSummary, AnswerStats, AuditEntry, KbDocument, KnowledgeGap, StaffUser } from '../../core/models';
import { durationLabel } from '../../core/time';

type Tab = 'analytics' | 'knowledge' | 'gaps' | 'staff' | 'audit';

/** Admin page: the AI's knowledge base, staff accounts and the tool audit log. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-admin-page',
  imports: [DatePipe, ReactiveFormsModule],
  templateUrl: './admin-page.component.html',
  styleUrl: './admin-page.component.scss',
})
export class AdminPageComponent implements OnInit {
  private readonly api = inject(ApiService);
  private readonly fb = inject(FormBuilder).nonNullable;

  readonly tab = signal<Tab>('knowledge');
  readonly documents = signal<KbDocument[]>([]);
  readonly staff = signal<StaffUser[]>([]);
  readonly audit = signal<AuditEntry[]>([]);
  readonly gaps = signal<KnowledgeGap[]>([]);
  readonly summary = signal<AnalyticsSummary | null>(null);
  readonly answerStats = signal<AnswerStats | null>(null);
  readonly duration = durationLabel;
  readonly percent = percent;
  readonly busy = signal(false);
  readonly message = signal<string | null>(null);
  readonly error = signal<string | null>(null);

  readonly staffForm = this.fb.group({
    fullName: ['', Validators.required],
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required, Validators.minLength(8)]],
    role: ['AGENT' as 'AGENT' | 'ADMIN'],
  });

  ngOnInit(): void {
    this.show('knowledge');
  }

  show(tab: Tab): void {
    this.tab.set(tab);
    this.message.set(null);
    this.error.set(null);
    if (tab === 'knowledge') this.api.documents().subscribe({ next: (d) => this.documents.set(d), error: () => this.fail('documents') });
    if (tab === 'staff') this.api.staff().subscribe({ next: (u) => this.staff.set(u.filter((x) => x.role !== 'CUSTOMER')), error: () => this.fail('staff') });
    if (tab === 'analytics') {
      this.api.analytics().subscribe({ next: (a) => this.summary.set(a), error: () => this.fail('ticket analytics') });
      this.api.answerStats().subscribe({ next: (a) => this.answerStats.set(a), error: () => this.fail('answer stats') });
    }
    if (tab === 'gaps') this.api.knowledgeGaps().subscribe({ next: (g) => this.gaps.set(g), error: () => this.fail('knowledge gaps') });
    if (tab === 'audit') this.api.auditLog().subscribe({ next: (a) => this.audit.set(a), error: () => this.fail('audit log') });
  }

  upload(input: HTMLInputElement): void {
    const file = input.files?.[0];
    if (!file) return;
    if (!/\.(md|markdown|txt)$/i.test(file.name)) {
      this.error.set('Upload a .md or .txt file.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.api.uploadDocument(file).subscribe({
      next: ({ status, document }) => {
        this.busy.set(false);
        input.value = '';
        const word = status === 'unchanged' ? 'is unchanged' : status === 'updated' ? `updated to version ${document.version}` : 'added';
        this.message.set(`${document.title} ${word} (${document.chunkCount} chunks).`);
        this.documents.update((docs) => [document, ...docs.filter((d) => d.id !== document.id)]);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(e?.error?.message ?? 'Upload failed.');
      },
    });
  }

  remove(doc: KbDocument): void {
    if (!confirm(`Remove "${doc.title}" from the knowledge base? The assistant will stop using it.`)) return;
    this.api.deleteDocument(doc.id).subscribe({
      next: () => {
        this.documents.update((docs) => docs.filter((d) => d.id !== doc.id));
        this.message.set(`${doc.title} removed.`);
      },
      error: () => this.error.set('Could not remove the document.'),
    });
  }

  addStaff(): void {
    if (this.staffForm.invalid) {
      this.staffForm.markAllAsTouched();
      this.error.set('Fill in every field. Passwords have at least 8 characters.');
      return;
    }
    const { fullName, email, password, role } = this.staffForm.getRawValue();
    this.busy.set(true);
    this.api.createStaff(fullName.trim(), email.trim(), password, role).subscribe({
      next: (user) => {
        this.busy.set(false);
        this.staffForm.reset({ fullName: '', email: '', password: '', role: 'AGENT' });
        this.staff.update((list) => [user, ...list]);
        this.message.set(`${user.fullName} can now sign in as ${user.role.toLowerCase()}.`);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(e?.status === 409 ? 'That email already has an account.' : (e?.error?.message ?? 'Could not create the account.'));
      },
    });
  }

  private fail(what: string): void {
    this.error.set(`Could not load the ${what}.`);
  }
}

/** Percent with one decimal, or a dash when there is nothing to divide. */
export function percent(part: number, whole: number): string {
  return whole ? `${Math.round((1000 * part) / whole) / 10}%` : '—';
}
