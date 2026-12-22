import { ChatMessage } from './models';

/**
 * Adds messages to the list once each, in time order. The same message can arrive twice:
 * as the POST response and again as the WebSocket broadcast, or again after a reconnect reload.
 */
export function mergeMessages(current: ChatMessage[], incoming: ChatMessage[]): ChatMessage[] {
  const byId = new Map(current.map((m) => [m.id, m]));
  for (const m of incoming) {
    byId.set(m.id, m);
  }
  return [...byId.values()].sort((a, b) => a.createdAt.localeCompare(b.createdAt) || a.id.localeCompare(b.id));
}
