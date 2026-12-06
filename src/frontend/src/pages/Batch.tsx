import { useState } from 'react';
import { Badge, Button, Card, DataTable, Empty, ErrorBanner, PageHeader, Segmented, Spinner, Stat, StatGrid, cx } from '../components/ui';
import { api } from '../lib/api';
import { download, toCsv } from '../lib/csv';
import { bp, fixed, fmtInt, fmtMicros, grouped, pct } from '../lib/format';
import type { BatchResult, BatchRow } from '../lib/types';

type Filter = 'all' | 'ok' | 'error';
const EXPORT_COLUMNS: (keyof BatchRow)[] = ['row', 'id', 'status', 'mode', 'settlementDate', 'cleanPrice', 'dirtyPrice', 'accruedInterest', 'yield', 'zSpread',
  'macaulayDuration', 'modifiedDuration', 'convexity', 'dv01Per100', 'settlementAmount', 'error'];

export function BatchPage() {
  const [res, setRes] = useState<BatchResult>();
  const [fileName, setFileName] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [filter, setFilter] = useState<Filter>('all');
  const [drag, setDrag] = useState(false);

  async function run(file: File | Blob, name: string) {
    setBusy(true);
    setError(null);
    setFileName(name);
    try { setRes(await api.batchCsv(file)); setFilter('all'); } catch (e) { setError(e); setRes(undefined); } finally { setBusy(false); }
  }

  async function loadSample() {
    try {
      const text = await api.sampleCsv();
      await run(new Blob([text], { type: 'text/csv' }), 'sample_portfolio.csv');
    } catch (e) { setError(e); }
  }

  const rows = (res?.rows ?? []).filter((r) => filter === 'all' || (filter === 'ok' ? r.status === 'OK' : r.status === 'ERROR'));
  const s = res?.summary;

  return (
    <div className="space-y-5">
      <PageHeader title="Batch Pricing"
        description="Upload a portfolio CSV. Rows are priced concurrently on a fixed CPU-sized thread pool; output order matches input order and a bad row is reported without stopping the batch."
        actions={<>
          <a href="/api/v1/batch/template" download className="inline-flex h-8 items-center rounded-md border border-slate-300 px-3 text-[13px] font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800">Download template</a>
          <Button variant="secondary" onClick={() => void loadSample()} disabled={busy}>Price sample portfolio</Button>
        </>} />
      <ErrorBanner error={error} />

      <label onDragOver={(e) => { e.preventDefault(); setDrag(true); }} onDragLeave={() => setDrag(false)}
        onDrop={(e) => { e.preventDefault(); setDrag(false); const f = e.dataTransfer.files[0]; if (f) void run(f, f.name); }}
        className={cx('flex cursor-pointer flex-col items-center justify-center rounded-lg border-2 border-dashed px-6 py-8 text-center transition-colors',
          drag ? 'border-emerald-500 bg-emerald-50/50 dark:bg-emerald-950/20' : 'border-slate-300 bg-white hover:border-slate-400 dark:border-slate-700 dark:bg-slate-900')}>
        <input type="file" accept=".csv,text/csv" className="sr-only" onChange={(e) => { const f = e.target.files?.[0]; if (f) void run(f, f.name); e.target.value = ''; }} />
        <svg viewBox="0 0 20 20" className="mb-2 h-6 w-6 text-slate-400" fill="currentColor" aria-hidden><path d="M10 3 5 8h3v5h4V8h3l-5-5ZM4 15h12v2H4v-2Z" /></svg>
        <div className="text-[13px] font-medium text-slate-700 dark:text-slate-200">{busy ? <><Spinner /> Pricing {fileName}…</> : 'Drop a CSV here or click to choose a file'}</div>
        <div className="mt-1 text-xs text-slate-500 dark:text-slate-400">Up to 100,000 rows · 25 MB. Columns follow the template (one row per bond, mode YIELD / PRICE / CURVE).</div>
      </label>

      {!res ? <Card><Empty>No batch priced yet.</Empty></Card> : <>
        <Card title={`Results · ${fileName}`}
          actions={<>
            <Segmented<Filter> value={filter} onChange={setFilter} options={[{ value: 'all', label: `All ${s!.rows}` }, { value: 'ok', label: `OK ${s!.succeeded}` }, { value: 'error', label: `Errors ${s!.failed}` }]} />
            <Button variant="secondary" onClick={() => download(fileName.replace(/\.csv$/i, '') + '_priced.csv', toCsv(res.rows, EXPORT_COLUMNS))}>Export CSV</Button>
          </>}>
          <StatGrid cols={5}>
            <Stat label="Rows" value={fmtInt(s!.rows)} />
            <Stat label="Priced" value={fmtInt(s!.succeeded)} tone="pos" />
            <Stat label="Rejected" value={fmtInt(s!.failed)} tone={s!.failed ? 'neg' : undefined} sub={s!.failed ? 'see error column' : undefined} />
            <Stat label="Wall time" value={fmtMicros(s!.elapsedMicros)} sub={`${s!.threads} threads`} />
            <Stat label="Throughput" value={`${fmtInt(s!.throughputPerSecond)}/s`} sub="pricing only, excludes CSV parsing" />
          </StatGrid>
        </Card>
        <Card bodyClass="p-0">
          <DataTable<BatchRow> rows={rows} rowKey={(r) => r.row} maxHeight={560} caption="Batch results"
            rowClass={(r) => (r.status === 'ERROR' ? 'bg-red-50/40 dark:bg-red-950/20' : '')}
            columns={[
              { key: 'row', label: 'Row', align: 'right', render: (r) => r.row },
              { key: 'id', label: 'ID', render: (r) => <span className="font-mono text-xs">{r.id}</span> },
              { key: 'st', label: 'Status', render: (r) => <Badge tone={r.status === 'OK' ? 'good' : 'bad'}>{r.status}</Badge> },
              { key: 'mode', label: 'Mode', render: (r) => r.mode ?? '—' },
              { key: 'set', label: 'Settle', render: (r) => <span className="num">{r.settlementDate ?? '—'}</span> },
              { key: 'cp', label: 'Clean', align: 'right', render: (r) => fixed(r.cleanPrice, 6) },
              { key: 'dp', label: 'Dirty', align: 'right', render: (r) => fixed(r.dirtyPrice, 6) },
              { key: 'ai', label: 'Accrued', align: 'right', render: (r) => fixed(r.accruedInterest, 6) },
              { key: 'y', label: 'Yield', align: 'right', render: (r) => pct(r.yield, 4) },
              { key: 'z', label: 'Z-spread', align: 'right', render: (r) => (r.zSpread ? bp(r.zSpread) : '—') },
              { key: 'md', label: 'Mod. dur', align: 'right', render: (r) => fixed(r.modifiedDuration, 4) },
              { key: 'cx', label: 'Convexity', align: 'right', render: (r) => fixed(r.convexity, 3) },
              { key: 'dv', label: 'DV01/100', align: 'right', render: (r) => fixed(r.dv01Per100, 6) },
              { key: 'amt', label: 'Settlement amt', align: 'right', render: (r) => grouped(r.settlementAmount) },
              { key: 'err', label: 'Error', render: (r) => r.error ? <span className="block max-w-md truncate whitespace-normal text-xs text-red-700 dark:text-red-400" title={r.error}>{r.error}</span> : '' },
            ]} />
        </Card>
      </>}
    </div>
  );
}
