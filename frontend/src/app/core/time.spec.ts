import { dueLabel } from './time';

describe('dueLabel', () => {
  const now = Date.parse('2026-12-22T10:00:00Z');
  it('shows time left', () => expect(dueLabel('2026-12-22T13:10:00Z', now)).toBe('in 3h 10m'));
  it('shows overdue time', () => expect(dueLabel('2026-12-22T09:56:00Z', now)).toBe('4m overdue'));
  it('handles a missing date', () => expect(dueLabel(null, now)).toBe('—'));
});
