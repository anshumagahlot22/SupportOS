/** "in 3h 10m", "in 12m" or "4m overdue", relative to now. */
export function dueLabel(iso: string | null, now: number = Date.now()): string {
  if (!iso) return '—';
  const diff = Math.round((new Date(iso).getTime() - now) / 60000);
  const abs = Math.abs(diff);
  const text = abs >= 60 ? `${Math.floor(abs / 60)}h ${abs % 60}m` : `${abs}m`;
  return diff >= 0 ? `in ${text}` : `${text} overdue`;
}
