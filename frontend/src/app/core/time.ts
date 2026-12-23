/** "in 3h 10m", "in 12m" or "4m overdue", relative to now. */
export function dueLabel(iso: string | null, now: number = Date.now()): string {
  if (!iso) return '—';
  const diff = Math.round((new Date(iso).getTime() - now) / 60000);
  const abs = Math.abs(diff);
  const text = abs >= 60 ? `${Math.floor(abs / 60)}h ${abs % 60}m` : `${abs}m`;
  return diff >= 0 ? `in ${text}` : `${text} overdue`;
}

/** "45 s", "7 min", "2 h 5 min" for a duration in seconds; a dash when unknown. */
export function durationLabel(seconds: number | null | undefined): string {
  if (seconds == null) return '—';
  if (seconds < 60) return `${Math.round(seconds)} s`;
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) return `${minutes} min`;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return m ? `${h} h ${m} min` : `${h} h`;
}
