// Client-side CSV helpers: export of displayed results and parsing of pasted bid books.

export function escapeCsv(v: unknown): string {
  if (v === null || v === undefined) return '';
  const s = String(v);
  return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

export function toCsv<T extends object>(rows: T[], columns: (keyof T)[]): string {
  const head = columns.map((c) => escapeCsv(String(c))).join(',');
  const body = rows.map((r) => columns.map((c) => escapeCsv(r[c])).join(','));
  return [head, ...body].join('\n') + '\n';
}

export function download(filename: string, content: string, type = 'text/csv;charset=utf-8') {
  const url = URL.createObjectURL(new Blob([content], { type }));
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

/** Parses "price,quantity" lines (header optional, comma/semicolon/tab separated). Returns rows and line errors. */
export function parseBidLines(text: string): { bids: { price: string; quantity: string }[]; errors: string[] } {
  const bids: { price: string; quantity: string }[] = [];
  const errors: string[] = [];
  text.split(/\r?\n/).forEach((line, i) => {
    const t = line.trim();
    if (!t) return;
    const parts = t.split(/[,;\t]/).map((p) => p.trim());
    if (i === 0 && isNaN(Number(parts[0]))) return; // header
    if (parts.length < 2 || !/^\d+(\.\d+)?$/.test(parts[0]) || !/^\d+(\.\d+)?$/.test(parts[1])) {
      errors.push(`line ${i + 1}: expected "price,quantity"`);
      return;
    }
    bids.push({ price: parts[0], quantity: parts[1] });
  });
  return { bids, errors };
}
