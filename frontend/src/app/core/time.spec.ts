import { durationLabel, dueLabel } from './time';

describe('dueLabel', () => {
  const now = Date.parse('2026-12-22T10:00:00Z');
  it('shows time left', () => expect(dueLabel('2026-12-22T13:10:00Z', now)).toBe('in 3h 10m'));
  it('shows overdue time', () => expect(dueLabel('2026-12-22T09:56:00Z', now)).toBe('4m overdue'));
  it('handles a missing date', () => expect(dueLabel(null, now)).toBe('—'));
});

describe('durationLabel', () => {
  it('reads like a person would say it', () => {
    expect(durationLabel(null)).toBe('—');
    expect(durationLabel(42)).toBe('42 s');
    expect(durationLabel(420)).toBe('7 min');
    expect(durationLabel(7500)).toBe('2 h 5 min');
  });
});
