import { Injectable, OnDestroy, inject, signal } from '@angular/core';
import { Client, IMessage, StompSubscription } from '@stomp/stompjs';
import { Observable } from 'rxjs';
import { AuthService } from './auth.service';
import { AiStatus, ChatMessage } from './models';

/**
 * One STOMP connection for the whole app. The access token goes in the CONNECT frame (browsers
 * can't set headers on a WebSocket upgrade). Subscriptions are kept and re-made after a reconnect.
 */
@Injectable({ providedIn: 'root' })
export class ChatSocketService implements OnDestroy {
  private readonly auth = inject(AuthService);
  private client: Client | null = null;
  private nextId = 0;
  /** Live subscriptions by id; all of them are re-made after every reconnect. */
  private readonly wanted = new Map<number, { destination: string; handler: (m: IMessage) => void; sub?: StompSubscription }>();
  readonly connected = signal(false);

  private ensureClient(): Client {
    if (this.client) {
      return this.client;
    }
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    const client = new Client({
      brokerURL: `${scheme}://${location.host}/ws`,
      reconnectDelay: 3000,
      // read the token on every (re)connect, so a refreshed token is used after a drop
      beforeConnect: () => {
        client.connectHeaders = { Authorization: `Bearer ${this.auth.accessToken() ?? ''}` };
      },
      onConnect: () => {
        this.connected.set(true);
        for (const entry of this.wanted.values()) {
          entry.sub = client.subscribe(entry.destination, entry.handler);
        }
      },
      onWebSocketClose: () => this.connected.set(false),
    });
    client.activate();
    this.client = client;
    return client;
  }

  messages(conversationId: string): Observable<ChatMessage> {
    return this.topic<ChatMessage>(`/topic/conversations/${conversationId}`);
  }

  aiStatus(conversationId: string): Observable<AiStatus> {
    return this.topic<AiStatus>(`/topic/conversations/${conversationId}/ai`);
  }

  private topic<T>(destination: string): Observable<T> {
    return new Observable<T>((subscriber) => {
      const client = this.ensureClient();
      const id = this.nextId++;
      const entry: { destination: string; handler: (m: IMessage) => void; sub?: StompSubscription } = {
        destination,
        handler: (frame) => subscriber.next(JSON.parse(frame.body) as T),
      };
      this.wanted.set(id, entry);
      if (client.connected) {
        entry.sub = client.subscribe(destination, entry.handler);
      }
      return () => {
        this.wanted.delete(id);
        if (client.connected) {
          entry.sub?.unsubscribe();
        }
      };
    });
  }

  disconnect(): void {
    this.wanted.clear();
    this.client?.deactivate();
    this.client = null;
    this.connected.set(false);
  }

  ngOnDestroy(): void {
    this.disconnect();
  }
}
