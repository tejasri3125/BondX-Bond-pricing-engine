// Display formatting. Values are exact decimal strings from the API; formatting is the only place they are rounded
// further, and only for display. Numbers used by charts are converted with num().

export const num = (v: string | number | null | undefined): number =>
  v === null || v === undefined || v === '' ? NaN : typeof v === 'number' ? v : Number(v);

/** Formats a decimal string to a fixed number of places without going through float for the digits kept. */
export function fixed(v: string | number | null | undefined, places: number): string {
  if (v === null || v === undefined || v === '') return '—';
  const s = typeof v === 'number' ? v.toString() : v;
  if (!/^-?\d+(\.\d+)?$/.test(s)) {
    const n = Number(s);
    return Number.isFinite(n) ? n.toFixed(places) : '—';
  }
  const neg = s.startsWith('-');
  const [intRaw, frac = ''] = (neg ? s.slice(1) : s).split('.');
  // round half-even at `places` using string arithmetic
  const digits = (intRaw + frac.padEnd(places + 1, '0')).split('').map(Number);
  const cut = intRaw.length + places;
  const rest = frac.slice(places);
  const keep = digits.slice(0, cut);
  const first = digits[cut] ?? 0;
  const tailNonZero = /[1-9]/.test(rest.slice(1));
  const lastKept = keep.length ? keep[keep.length - 1] : 0;
  const roundUp = first > 5 || (first === 5 && (tailNonZero || lastKept % 2 === 1));
  if (roundUp) {
    let i = keep.length - 1;
    while (i >= 0) {
      if (keep[i] === 9) { keep[i] = 0; i--; } else { keep[i]++; break; }
    }
    if (i < 0) keep.unshift(1);
  }
  const intLen = keep.length - places;
  const intPart = keep.slice(0, intLen).join('') || '0';
  const fracPart = keep.slice(intLen).join('');
  const out = places > 0 ? `${intPart}.${fracPart}` : intPart;
  const isZero = /^[0.]+$/.test(out);
  return (neg && !isZero ? '-' : '') + out;
}

/** Thousands separators on a fixed-decimal string. */
export function grouped(v: string | number | null | undefined, places = 2): string {
  const f = fixed(v, places);
  if (f === '—') return f;
  const neg = f.startsWith('-');
  const [i, d] = (neg ? f.slice(1) : f).split('.');
  const g = i.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
  return (neg ? '-' : '') + g + (d !== undefined ? '.' + d : '');
}

/** Decimal rate (0.0525) -> "5.2500%". */
export function pct(v: string | number | null | undefined, places = 4): string {
  if (v === null || v === undefined || v === '') return '—';
  const s = typeof v === 'number' ? v.toString() : v;
  return fixed(shiftDecimal(s, 2), places) + '%';
}

/** Decimal rate -> basis points. */
export function bp(v: string | number | null | undefined, places = 1): string {
  if (v === null || v === undefined || v === '') return '—';
  const s = typeof v === 'number' ? v.toString() : v;
  return fixed(shiftDecimal(s, 4), places) + ' bp';
}

/** Multiply a decimal string by 10^n exactly (string shift, no float). */
export function shiftDecimal(s: string, n: number): string {
  if (!/^-?\d+(\.\d+)?$/.test(s)) return String(Number(s) * Math.pow(10, n));
  const neg = s.startsWith('-');
  const [i, f = ''] = (neg ? s.slice(1) : s).split('.');
  const frac = f.padEnd(n, '0');
  const int = (i + frac.slice(0, n)).replace(/^0+(?=\d)/, '');
  const rest = frac.slice(n);
  return (neg ? '-' : '') + int + (rest ? '.' + rest : '');
}

export const fmtMicros = (us: number) => (us >= 1000 ? `${(us / 1000).toFixed(2)} ms` : `${us.toFixed(1)} µs`);
export const fmtInt = (n: number) => Math.round(n).toLocaleString('en-US');

export function tenorLabel(years: string | number): string {
  const y = num(years);
  if (y < 1) return `${Math.round(y * 12 * 10) / 10}M`;
  return `${Math.round(y * 100) / 100}Y`;
}

/** First date of each calendar month in a sorted list of ISO dates: one axis tick per month, no duplicates. */
export function monthTicks(dates: string[]): string[] {
  const out: string[] = [];
  let last = '';
  for (const d of dates) {
    const m = d.slice(0, 7);
    if (m !== last) { out.push(d); last = m; }
  }
  return out;
}
