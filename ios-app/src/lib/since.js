/** "há 3 dias" pelo dia do calendário, para combinar com a data ao lado (fmtAgo arredonda por horas). */
export function fmtSince(t, now = Date.now()) {
  const m = Math.floor((now - t) / 60000);
  if (m < 2) return 'agora mesmo';
  if (m < 60) return `há ${m} min`;
  const day = (x) => new Date(x).setHours(0, 0, 0, 0);
  const d = Math.round((day(now) - day(t)) / 864e5);
  if (d < 1) return `há ${Math.floor(m / 60)} h`;
  return d === 1 ? 'ontem' : `há ${d} dias`;
}

/** "24/12/2026 às 21:40" */
export function fmtStamp(t) {
  const x = new Date(t);
  const p = (n) => String(n).padStart(2, '0');
  return `${p(x.getDate())}/${p(x.getMonth() + 1)}/${x.getFullYear()} às ${p(x.getHours())}:${p(x.getMinutes())}`;
}
