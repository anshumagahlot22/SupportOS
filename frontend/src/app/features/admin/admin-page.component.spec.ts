import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AdminPageComponent } from './admin-page.component';

const doc = { id: 'd1', title: 'Refunds and returns', source: 'refunds-and-returns.md', version: 1, chunkCount: 6, updatedAt: '2026-12-23T08:00:00Z' };

describe('AdminPageComponent', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [AdminPageComponent], providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('lists documents and reports a re-upload as a new version', async () => {
    const fixture = TestBed.createComponent(AdminPageComponent);
    fixture.detectChanges();
    backend.expectOne('/api/ai/kb/documents').flush([doc]);
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Refunds and returns');

    const input = document.createElement('input');
    const file = new File(['# Refunds'], 'refunds-and-returns.md', { type: 'text/markdown' });
    Object.defineProperty(input, 'files', { value: [file] });
    fixture.componentInstance.upload(input);
    const req = backend.expectOne('/api/ai/kb/documents/upload');
    expect((req.request.body as FormData).get('file')).toBe(file);
    req.flush({ status: 'updated', document: { ...doc, version: 2, chunkCount: 7 } });
    expect(fixture.componentInstance.message()).toBe('Refunds and returns updated to version 2 (7 chunks).');
    expect(fixture.componentInstance.documents()).toHaveLength(1);
  });

  it('refuses other file types without calling the server', () => {
    const fixture = TestBed.createComponent(AdminPageComponent);
    fixture.detectChanges();
    backend.expectOne('/api/ai/kb/documents').flush([]);
    const input = document.createElement('input');
    Object.defineProperty(input, 'files', { value: [new File(['%PDF'], 'policy.pdf')] });
    fixture.componentInstance.upload(input);
    backend.expectNone('/api/ai/kb/documents/upload');
    expect(fixture.componentInstance.error()).toContain('.md');
  });

  it('creates a staff account and explains a duplicate email', () => {
    const fixture = TestBed.createComponent(AdminPageComponent);
    fixture.detectChanges();
    backend.expectOne('/api/ai/kb/documents').flush([]);
    fixture.componentInstance.show('staff');
    backend.expectOne((r) => r.url === '/api/admin/users').flush({ content: [], page: {} });

    const c = fixture.componentInstance;
    c.staffForm.setValue({ fullName: 'Ravi Kumar', email: 'ravi@example.com', password: 'temp-pass-1', role: 'AGENT' });
    c.addStaff();
    const create = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/admin/users');
    expect(create.request.body).toEqual({ fullName: 'Ravi Kumar', email: 'ravi@example.com', password: 'temp-pass-1', role: 'AGENT' });
    create.flush({ code: 'EMAIL_TAKEN' }, { status: 409, statusText: 'Conflict' });
    expect(c.error()).toBe('That email already has an account.');
  });

  it('shows the analytics tiles from both services', async () => {
    const fixture = TestBed.createComponent(AdminPageComponent);
    fixture.detectChanges();
    backend.expectOne('/api/ai/kb/documents').flush([]);
    fixture.componentInstance.show('analytics');
    backend.expectOne((r) => r.url === '/api/analytics/summary').flush({
      days: 30, tickets: 40, resolved: 20, autoResolved: 13, autoResolutionPercent: 65, medianFirstReplySeconds: 4,
      medianFirstHumanResponseSeconds: 540, openNow: 20,
    });
    backend.expectOne((r) => r.url === '/api/ai/stats').flush({ answers: 50, answeredWithoutHuman: 38, p95LatencyMs: 640, helpfulVotes: 9, votes: 10 });
    fixture.detectChanges();
    await fixture.whenStable();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('65%');
    expect(text).toContain('9 min');
    expect(text).toContain('90%');
    expect(text).toContain('76%');
  });
});
