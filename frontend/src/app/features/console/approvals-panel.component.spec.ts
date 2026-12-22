import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ApprovalsPanelComponent } from './approvals-panel.component';

const approval = {
  id: 'ap-1',
  conversationId: 'cust-1:conv-9',
  customerId: 'cust-1',
  orderNumber: 'ORD-5001',
  amount: '2599.00',
  reason: 'OVER_AUTO_LIMIT',
  status: 'PENDING',
  requestedAt: '2026-12-22T10:00:00Z',
};

const tick = () => new Promise((resolve) => setTimeout(resolve, 0));

describe('ApprovalsPanelComponent', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ApprovalsPanelComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    backend = TestBed.inject(HttpTestingController);
  });

  it('approves, then posts the agent reply into the customer chat', async () => {
    const fixture = TestBed.createComponent(ApprovalsPanelComponent);
    fixture.detectChanges();
    await tick(); // the first poll runs on timer(0)
    backend.expectOne('/api/ai/agent/approvals').flush([approval]);
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('₹2,599.00');

    fixture.componentInstance.notes['ap-1'] = '  Sorry for the trouble  ';
    fixture.componentInstance.decide(approval, true);
    const decide = backend.expectOne('/api/ai/agent/approvals/ap-1');
    expect(decide.request.body).toEqual({ approved: true, note: 'Sorry for the trouble' });
    decide.flush({ approval: { ...approval, status: 'EXECUTED' }, customerReply: "Done. I've refunded ₹2,599.00." });

    const post = backend.expectOne('/api/conversations/conv-9/messages');
    expect(post.request.body).toEqual({ content: "Done. I've refunded ₹2,599.00." });
    expect(fixture.componentInstance.approvals()).toEqual([]);
    expect(fixture.componentInstance.message()).toContain('Approved ORD-5001');
  });

  it('drops an approval someone else already decided', async () => {
    const fixture = TestBed.createComponent(ApprovalsPanelComponent);
    fixture.detectChanges();
    await tick(); // the first poll runs on timer(0)
    backend.expectOne('/api/ai/agent/approvals').flush([approval]);
    fixture.componentInstance.decide(approval, false);
    backend.expectOne('/api/ai/agent/approvals/ap-1').flush({ code: 'ALREADY_DECIDED' }, { status: 409, statusText: 'Conflict' });
    backend.expectNone('/api/conversations/conv-9/messages');
    expect(fixture.componentInstance.approvals()).toEqual([]);
    expect(fixture.componentInstance.message()).toContain('already decided');
  });
});
