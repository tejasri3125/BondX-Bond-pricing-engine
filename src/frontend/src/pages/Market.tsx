import { useEffect, useMemo, useState } from 'react';
import { CartesianGrid, Line, LineChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Badge, Button, Card, DataTable, Empty, ErrorBanner, Field, PageHeader, Segmented, Select, Spinner } from '../components/ui';
import { ChartTooltip, Legend, axisProps, nodeDot, useChartTheme } from '../components/charts';
import { api } from '../lib/api';
import { fixed, monthTicks, num, pct, tenorLabel } from '../lib/format';
import type { CurveResponse, CurveRow, CurveSummary, HistoryPoint } from '../lib/types';

type CurveView = 'par' | 'zero' | 'forward';
const HISTORY_TENORS = ['3M', '2Y', '5Y', '10Y', '30Y'];

export function MarketPage() {
  const t = useChartTheme();
  const [summary, setSummary] = useState<CurveSummary>();
  const [date, setDate] = useState('');
  const [compare, setCompare] = useState('');
  const [curve, setCurve] = useState<CurveResponse>();
  const [cmpCurve, setCmpCurve] = useState<CurveResponse>();
  const [history, setHistory] = useState<HistoryPoint[]>([]);
  const [view, setView] = useState<CurveView>('par');
  const [custom, setCustom] = useState<CurveResponse>();
  const [customType, setCustomType] = useState('PAR');
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    api.curves().then((s) => {
      setSummary(s);
      setDate(s.latestDate);
      // default comparison: the first available date roughly one month earlier
      const d = s.availableDates;
      setCompare(d.length > 21 ? d[d.length - 22] : '');
    }).catch(setError);
    api.history(HISTORY_TENORS).then(setHistory).catch(setError);
  }, []);

  useEffect(() => {
    if (!date) return;
    setBusy(true);
    api.curve(date).then(setCurve).catch(setError).finally(() => setBusy(false));
  }, [date]);

  useEffect(() => {
    if (!compare) { setCmpCurve(undefined); return; }
    api.curve(compare).then(setCmpCurve).catch(setError);
  }, [compare]);

  const field = (r: CurveRow) => view === 'par' ? r.parYield : view === 'zero' ? r.zeroRateSemiAnnual : r.forwardRate;
  const chartData = useMemo(() => {
    if (!curve) return [];
    const byTenor = new Map<number, { t: number; a?: number; b?: number; node?: boolean }>();
    curve.curve.forEach((r) => {
      const v = field(r);
      if (v !== undefined) byTenor.set(num(r.tenorYears), { t: num(r.tenorYears), a: num(v) * 100, node: r.inputNode });
    });
    cmpCurve?.curve.forEach((r) => {
      const v = field(r);
      if (v === undefined) return;
      const k = num(r.tenorYears);
      byTenor.set(k, { ...(byTenor.get(k) ?? { t: k }), b: num(v) * 100 });
    });
    return [...byTenor.values()].sort((x, y) => x.t - y.t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [curve, cmpCurve, view]);

  const historyData = history.map((h) => ({ date: h.date, ...Object.fromEntries(Object.entries(h.rates).map(([k, v]) => [k, num(v) * 100])) }));
  const spreadData = history.filter((h) => h.spread2s10s !== undefined).map((h) => ({ date: h.date, s2s10s: num(h.spread2s10s) * 10000, s3m10y: num(h.spread3m10y) * 10000 }));
  const ticks = monthTicks(history.map((h) => h.date));
  const dateOptions = (summary?.availableDates ?? []).slice().reverse().map((d) => ({ value: d, label: d }));
  const viewLabel = { par: 'Par yield', zero: 'Zero rate (s.a.)', forward: 'Instantaneous forward' }[view];

  async function uploadCustom(file: File) {
    setError(null);
    try { setCustom(await api.bootstrapCsv(file, customType)); } catch (e) { setError(e); }
  }

  return (
    <div className="space-y-5">
      <PageHeader title="Market Data & Yield Curves"
        description={summary ? `${summary.source}. ${summary.dates} business days loaded (${summary.firstDate} → ${summary.latestDate})${summary.rejectedRows ? `, ${summary.rejectedRows} rows rejected by validation` : ''}. Zero and forward curves are bootstrapped by the engine from the par quotes.` : 'Loading Treasury data…'} />
      <ErrorBanner error={error} />

      <Card title={<span className="flex items-center gap-2">Treasury curve {busy && <Spinner />}</span>}
        subtitle="Par bootstrap on a semi-annual grid; log-linear interpolation of discount factors (piecewise-flat forwards)."
        actions={<Segmented<CurveView> value={view} onChange={setView} options={[{ value: 'par', label: 'Par' }, { value: 'zero', label: 'Zero' }, { value: 'forward', label: 'Forward' }]} />}>
        <div className="mb-4 grid gap-3 sm:grid-cols-[200px_200px_1fr] sm:items-end">
          <Field label="Curve date"><Select value={date} onChange={(e) => setDate(e.target.value)} options={dateOptions} /></Field>
          <Field label="Compare with"><Select value={compare} onChange={(e) => setCompare(e.target.value)} options={[{ value: '', label: 'None' }, ...dateOptions]} /></Field>
          <div className="pb-1 sm:justify-self-end">
            <Legend items={[{ color: t.series[0], label: `${viewLabel} · ${curve?.date ?? ''}` }, ...(cmpCurve ? [{ color: t.series[2], label: `${viewLabel} · ${cmpCurve.date}`, dashed: true }] : [])]} />
          </div>
        </div>
        {chartData.length === 0 ? <Empty>No curve loaded.</Empty> : (
          <div className="h-80">
            <ResponsiveContainer>
              <LineChart data={chartData} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                <CartesianGrid stroke={t.grid} vertical={false} />
                <XAxis dataKey="t" type="number" domain={[0, 30]} ticks={[0, 2, 5, 7, 10, 20, 30]} {...axisProps(t)} tickFormatter={(v: number) => `${v}Y`} />
                <YAxis {...axisProps(t)} width={48} domain={['auto', 'auto']} tickFormatter={(v: number) => `${v.toFixed(2)}%`} />
                <Tooltip content={({ active, payload }) => active && payload?.length ? (
                  <ChartTooltip title={tenorLabel(payload[0].payload.t)} rows={[
                    ...(payload[0].payload.a !== undefined ? [{ color: t.series[0], label: curve?.date ?? '', value: `${Number(payload[0].payload.a).toFixed(4)}%` }] : []),
                    ...(payload[0].payload.b !== undefined ? [{ color: t.series[2], label: cmpCurve?.date ?? '', value: `${Number(payload[0].payload.b).toFixed(4)}%` }] : [])]} />) : null} />
                <Line dataKey="a" stroke={t.series[0]} strokeWidth={2} dot={view === 'par' ? nodeDot(t.series[0], t.surface) : false} connectNulls isAnimationActive={false} type={view === 'forward' ? 'stepAfter' : 'linear'} />
                {cmpCurve && <Line dataKey="b" stroke={t.series[2]} strokeWidth={2} strokeDasharray="5 4" dot={false} connectNulls isAnimationActive={false} type={view === 'forward' ? 'stepAfter' : 'linear'} />}
              </LineChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>

      <div className="grid gap-5 2xl:grid-cols-2">
        <Card title="Rate history" subtitle="Daily par yields, selected tenors"
          actions={<Legend items={HISTORY_TENORS.map((k, i) => ({ color: t.series[i], label: k }))} />}>
          {historyData.length === 0 ? <Empty>Loading…</Empty> : (
            <div className="h-72">
              <ResponsiveContainer>
                <LineChart data={historyData} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="date" {...axisProps(t)} ticks={ticks} interval={0} minTickGap={8} tickFormatter={(d: string) => d.slice(0, 7)} />
                  <YAxis {...axisProps(t)} width={48} domain={['auto', 'auto']} tickFormatter={(v: number) => `${v.toFixed(1)}%`} />
                  <Tooltip content={({ active, payload, label }) => active && payload?.length ? (
                    <ChartTooltip title={String(label)} rows={HISTORY_TENORS.map((k, i) => ({ color: t.series[i], label: k, value: payload[0].payload[k] !== undefined ? `${Number(payload[0].payload[k]).toFixed(2)}%` : '—' }))} />) : null} />
                  {HISTORY_TENORS.map((k, i) => <Line key={k} dataKey={k} stroke={t.series[i]} strokeWidth={2} dot={false} isAnimationActive={false} />)}
                </LineChart>
              </ResponsiveContainer>
            </div>
          )}
        </Card>
        <Card title="Curve slope" subtitle="10Y minus 2Y and 10Y minus 3M, in basis points. Below zero = inverted."
          actions={<Legend items={[{ color: t.series[0], label: '2s10s' }, { color: t.series[1], label: '3m10y' }]} />}>
          {spreadData.length === 0 ? <Empty>Loading…</Empty> : (
            <div className="h-72">
              <ResponsiveContainer>
                <LineChart data={spreadData} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="date" {...axisProps(t)} ticks={ticks} interval={0} minTickGap={8} tickFormatter={(d: string) => d.slice(0, 7)} />
                  <YAxis {...axisProps(t)} width={44} tickFormatter={(v: number) => v.toFixed(0)} />
                  <ReferenceLine y={0} stroke={t.axis} />
                  <Tooltip content={({ active, payload, label }) => active && payload?.length ? (
                    <ChartTooltip title={String(label)} rows={[
                      { color: t.series[0], label: '2s10s', value: `${Number(payload[0].payload.s2s10s).toFixed(0)} bp` },
                      { color: t.series[1], label: '3m10y', value: `${Number(payload[0].payload.s3m10y).toFixed(0)} bp` }]} />) : null} />
                  <Line dataKey="s2s10s" stroke={t.series[0]} strokeWidth={2} dot={false} isAnimationActive={false} />
                  <Line dataKey="s3m10y" stroke={t.series[1]} strokeWidth={2} dot={false} isAnimationActive={false} />
                </LineChart>
              </ResponsiveContainer>
            </div>
          )}
        </Card>
      </div>

      <Card title={`Bootstrapped curve table${curve?.date ? ` · ${curve.date}` : ''}`} subtitle="Input nodes are the published par quotes; other rows are bootstrapped grid points.">
        {curve ? <CurveTable rows={curve.curve} /> : <Empty>Loading…</Empty>}
      </Card>

      <Card title="Custom curve bootstrap" subtitle="Upload a CSV with columns tenor_years,rate (decimal rates, e.g. 0.0425). The same engine bootstraps it; nothing is stored server-side."
        actions={<>
          <Select value={customType} onChange={(e) => setCustomType(e.target.value)} className="w-36" options={[{ value: 'PAR', label: 'Par yields' }, { value: 'ZERO', label: 'Zero rates' }]} />
          <label className="inline-flex h-8 cursor-pointer items-center rounded-md border border-slate-300 px-3 text-[13px] font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800">
            Upload CSV<input type="file" accept=".csv,text/csv" className="sr-only" onChange={(e) => { const f = e.target.files?.[0]; if (f) void uploadCustom(f); e.target.value = ''; }} />
          </label>
          {curve && <Button variant="ghost" onClick={() => {
            const csv = 'tenor_years,rate\n' + curve.quotes.map((q) => `${q.tenorYears},${q.rate}`).join('\n') + '\n';
            void uploadCustom(new File([csv], 'treasury.csv', { type: 'text/csv' }));
          }}>Use current Treasury quotes</Button>}
        </>}>
        {custom ? <><div className="mb-2"><Badge tone="info">{custom.quoteType} · {custom.quotes.length} quotes</Badge></div><CurveTable rows={custom.curve} /></> : <Empty>No custom curve uploaded.</Empty>}
      </Card>
    </div>
  );
}

function CurveTable({ rows }: { rows: CurveRow[] }) {
  return (
    <DataTable<CurveRow> rows={rows} rowKey={(r) => r.tenorYears} maxHeight={360} caption="Bootstrapped curve"
      rowClass={(r) => (r.inputNode ? 'font-medium' : 'text-slate-500')}
      columns={[
        { key: 't', label: 'Tenor', render: (r) => <span className="num">{tenorLabel(r.tenorYears)}{r.inputNode && <span className="ml-1.5 text-[10px] text-emerald-700 dark:text-emerald-400">input</span>}</span> },
        { key: 'p', label: 'Par yield', align: 'right', render: (r) => r.parYield ? pct(r.parYield, 4) : '—' },
        { key: 'd', label: 'Discount factor', align: 'right', render: (r) => fixed(r.discountFactor, 10) },
        { key: 'zc', label: 'Zero (cont.)', align: 'right', render: (r) => pct(r.zeroRateContinuous, 4) },
        { key: 'zs', label: 'Zero (s.a.)', align: 'right', render: (r) => pct(r.zeroRateSemiAnnual, 4) },
        { key: 'f', label: 'Forward', align: 'right', render: (r) => pct(r.forwardRate, 4) },
      ]} />
  );
}
