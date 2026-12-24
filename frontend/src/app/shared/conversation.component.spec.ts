import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { of } from 'rxjs';
import { ChatSocketService } from '../core/chat-socket.service';
import { ConversationComponent } from './conversation.component';
import { signal } from '@angular/core';

describe('ConversationComponent (agent)', () => {
  it('fills the composer with a suggested reply without citation markers', async () => {
    TestBed.configureTestingModule({
      imports: [ConversationComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ChatSocketService, useValue: { messages: () => of(), aiStatus: () => of(), connected: signal(true) } },
      ],
    });
    const backend = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ConversationComponent);
    fixture.componentRef.setInput('conversationId', 'conv-1');
    fixture.componentRef.setInput('viewer', 'agent');
    fixture.detectChanges();
    const history = backend.expectOne((r) => r.url === '/api/conversations/conv-1/messages');
    expect(history.request.params.get('latest')).toBe('true');
    history.flush({
      content: [{ id: 'm1', conversationId: 'conv-1', senderType: 'CUSTOMER', senderId: null, content: 'Can I return earbuds?', createdAt: '2026-12-24T10:00:00Z' }],
      page: {},
    });
    await fixture.whenStable();

    fixture.componentInstance.suggest();
    const req = backend.expectOne('/api/ai/agent/suggest');
    expect(req.request.body).toEqual({ messages: [{ senderType: 'CUSTOMER', content: 'Can I return earbuds?' }] });
    req.flush({ suggestion: 'Yes, earbuds can be returned within 7 days [1].', citations: [{ marker: 1, title: 'Refunds', heading: 'Refunds > Return window' }], mode: 'generated' });
    expect(fixture.componentInstance.draft()).toBe('Yes, earbuds can be returned within 7 days.');
    expect(fixture.componentInstance.suggestionSources()).toEqual(['Refunds > Return window']);
  });


  it('sends a thumbs-down with only the message and conversation ids', async () => {
    TestBed.configureTestingModule({
      imports: [ConversationComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ChatSocketService, useValue: { messages: () => of(), aiStatus: () => of(), connected: signal(true) } },
      ],
    });
    const backend = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ConversationComponent);
    fixture.componentRef.setInput('conversationId', 'conv-2');
    fixture.detectChanges();
    const ai = { id: 'm2', conversationId: 'conv-2', senderType: 'AI', senderId: null, content: 'Electronics have 7 days.', createdAt: '2026-12-24T10:00:05Z' };
    backend.expectOne((r) => r.url === '/api/conversations/conv-2/messages').flush({
      content: [{ id: 'm1', conversationId: 'conv-2', senderType: 'CUSTOMER', senderId: null, content: 'Can I return a shirt?', createdAt: '2026-12-24T10:00:00Z' }, ai],
      page: {},
    });
    await fixture.whenStable();

    fixture.componentInstance.vote(ai as never, false);
    const req = backend.expectOne('/api/ai/feedback');
    expect(req.request.body).toEqual({ messageId: 'm2', conversationId: 'conv-2', helpful: false });
    req.flush(null);
    expect(fixture.componentInstance.votes()).toEqual({ m2: false });
  });
});
