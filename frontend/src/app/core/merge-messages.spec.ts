import { mergeMessages } from './merge-messages';
import { ChatMessage } from './models';

const msg = (id: string, at: string, content = id): ChatMessage => ({
  id, conversationId: 'c', senderType: 'CUSTOMER', senderId: null, content, createdAt: at,
});

describe('mergeMessages', () => {
  it('keeps one copy when the POST response and the broadcast both arrive', () => {
    const afterPost = mergeMessages([msg('a', '2026-12-22T10:00:00Z')], [msg('b', '2026-12-22T10:01:00Z')]);
    const afterBroadcast = mergeMessages(afterPost, [msg('b', '2026-12-22T10:01:00Z')]);
    expect(afterBroadcast.map((m) => m.id)).toEqual(['a', 'b']);
  });

  it('puts messages in time order whatever order they arrive in', () => {
    const merged = mergeMessages([msg('late', '2026-12-22T10:05:00Z')], [msg('early', '2026-12-22T10:00:00Z')]);
    expect(merged.map((m) => m.id)).toEqual(['early', 'late']);
  });
});
