import { useEffect, useState } from 'react';
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Badge, Button, Card, Empty, ErrorBanner, PageHeader, Spinner, Stat, StatGrid } from '../components/ui';
import { ChartTooltip, Legend, axisProps, nodeDot, useChartTheme } from '../components/charts';
import type { RouteKey } from '../components/Layout';
import { api } from '../lib/api';
import { fmtInt, num, pct, tenorLabel } from '../lib/format';
import type { CurveResponse, HistoryPoint, SystemInfo } from '../lib/types';

const KEY_TENORS = ['3M', '2Y', '5Y', '10Y', '30Y'];

export function OverviewPage({ onNavigate }: { onNavigate: (r: RouteKey) => void }) {
  const t = useChartTheme();
  const [info, setInfo] = useState<SystemInfo>();
  const [curve, setCurve] = useState<CurveResponse>();
  const [history, setHistory] = useState<HistoryPoint[]>([]);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    let timer: number | undefined;
    const poll = () => api.system().then((s) => {
      setInfo(s);
      if (!s.startupEvaluation) timer = window.setTimeout(poll, 2000); // evaluation still running in background
    }).catch(setError);
    void poll();
    api.curves().then((s) => api.curve(s.latestDate)).then(setCurve).catch(setError);
    api.history(KEY_TENORS).then(setHistory).catch(setError);
    return () => window.clearTimeout(timer);
  }, []);

  const last = history.at(-1);
  const prev = history.at(-2);
  const chart = (curve?.curve ?? []).filter((r) => num(r.tenorYears) > 0)
    .map((r) => ({ t: num(r.tenorYears), node: r.inputNode, par: r.parYield !== undefined ? num(r.parYield) * 100 : undefined, zero: num(r.zeroRateSemiAnnual) * 100 }));
  const ev = info?.startupEvaluation;

  return (
    <div className="space-y-5">
      <PageHeader title="Overview"
        description="Deterministic fixed-income pricing in 34-digit decimal arithmetic, verified against published U.S. Treasury auction prices and property-based invariants." />
      <ErrorBanner error={error} />

      <Card title={`U.S. Treasury par yields${last ? ` · ${last.date}` : ''}`} subtitle={prev ? `Change vs ${prev.date}` : undefined}>
        {!last ? <Empty>Loading market data…</Empty> : (
          <StatGrid cols={6}>
            {KEY_TENORS.map((k) => {
              const v = last.rates[k];
              const d = prev?.rates[k] !== undefined && v !== undefined ? (num(v) - num(prev.rates[k])) * 10000 : undefined;
              return <Stat key={k} label={k} value={<span className="num">{pct(v, 3)}</span>}
                sub={d === undefined ? undefined : <span className="num">{d > 0 ? '▲ +' : d < 0 ? '▼ ' : ''}{d.toFixed(1)} bp</span>} />;
            })}
            <Stat label="2s10s" value={<span className="num">{last.spread2s10s !== undefined ? `${(num(last.spread2s10s) * 10000).toFixed(1)} bp` : '—'}</span>} sub={num(last.spread2s10s) < 0 ? 'inverted' : 'upward sloping'} />
          </StatGrid>
        )}
      </Card>

      <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
        <Card title="Par and bootstrapped zero curve" subtitle={curve ? `Curve date ${curve.date} · dots mark published par quotes` : undefined}
          actions={<Legend items={[{ color: t.series[0], label: 'Par yield' }, { color: t.series[1], label: 'Zero rate (s.a.)' }]} />}>
          {chart.length === 0 ? <Empty>Loading…</Empty> : (
            <div className="h-72">
              <ResponsiveContainer>
                <LineChart data={chart} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="t" type="number" domain={[0, 30]} ticks={[0, 2, 5, 7, 10, 20, 30]} {...axisProps(t)} tickFormatter={(v: number) => `${v}Y`} />
                  <YAxis {...axisProps(t)} width={48} domain={['auto', 'auto']} tickFormatter={(v: number) => `${v.toFixed(2)}%`} />
                  <Tooltip content={({ active, payload }) => active && payload?.length ? (
                    <ChartTooltip title={tenorLabel(payload[0].payload.t)} rows={[
                      ...(payload[0].payload.par !== undefined ? [{ color: t.series[0], label: 'Par', value: `${Number(payload[0].payload.par).toFixed(4)}%` }] : []),
                      { color: t.series[1], label: 'Zero', value: `${Number(payload[0].payload.zero).toFixed(4)}%` }]} />) : null} />
                  <Line dataKey="par" stroke={t.series[0]} strokeWidth={2} connectNulls dot={nodeDot(t.series[0], t.surface)} isAnimationActive={false} />
                  <Line dataKey="zero" stroke={t.series[1]} strokeWidth={2} dot={false} isAnimationActive={false} />
                </LineChart>
              </ResponsiveContainer>
            </div>
          )}
        </Card>

        <Card title={<span className="flex items-center gap-2">Startup self-check {ev ? (ev.passed ? <Badge tone="good">Passed</Badge> : <Badge tone="bad">Failed</Badge>) : <Spinner />}</span>}
          subtitle="Run automatically when the server starts, on the bundled sample data.">
          {!ev ? <Empty>Evaluation running in the background…</Empty> : (
            <dl className="space-y-2.5 text-[13px]">
              <Row label="Treasury notes/bonds priced exactly" value={`${ev.parity.couponPriceMatches} / ${ev.parity.couponCases}`} ok={ev.parity.couponPriceMatches === ev.parity.couponCases} />
              <Row label="Treasury accrued exact" value={`${ev.parity.couponAccruedMatches} / ${ev.parity.couponCases}`} ok={ev.parity.couponAccruedMatches === ev.parity.couponCases} />
              <Row label="Treasury bills priced exactly" value={`${ev.parity.billPriceMatches} / ${ev.parity.billCases}`} ok={ev.parity.billPriceMatches === ev.parity.billCases} />
              <Row label={`Invariant checks (seed ${ev.invariants.seed})`} value={`${fmtInt(ev.invariants.totalChecks)}, ${ev.invariants.failures.length} failed`} ok={ev.invariants.passed} />
              <Row label="Sample portfolio rows priced" value={`${ev.portfolio.summary.succeeded} ok, ${ev.portfolio.summary.failed} rejected`} ok />
              <div className="border-t border-slate-200 pt-2 text-xs text-slate-500 dark:border-slate-800 dark:text-slate-400">
                Rejected rows are deliberately invalid inputs in the sample (IDs starting BAD-). Completed in {fmtInt(ev.elapsedMillis)} ms · {info?.processors} CPUs · {info?.pricingThreads} pricing threads · {info?.javaVersion}
              </div>
            </dl>
          )}
        </Card>
      </div>

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        {([
          ['pricing', 'Price a bond', 'Yield ↔ price, or off the Treasury curve with a z-spread. Full cash-flow schedule.'],
          ['risk', 'Risk analytics', 'Duration, convexity, DV01, scenarios and key-rate durations.'],
          ['batch', 'Batch pricing', 'Upload a portfolio CSV; concurrent pricing with per-row errors.'],
          ['verification', 'Verification', 'Treasury auction parity and invariant checks on new random seeds.'],
        ] as [RouteKey, string, string][]).map(([k, title, text]) => (
          <Card key={k} className="flex flex-col" bodyClass="flex flex-1 flex-col">
            <h3 className="text-[13px] font-semibold text-slate-800 dark:text-slate-100">{title}</h3>
            <p className="mt-1 flex-1 text-xs leading-relaxed text-slate-500 dark:text-slate-400">{text}</p>
            <Button variant="secondary" className="mt-3 self-start" onClick={() => onNavigate(k)}>Open →</Button>
          </Card>
        ))}
      </div>
    </div>
  );
}

function Row({ label, value, ok }: { label: string; value: string; ok: boolean }) {
  return (
    <div className="flex items-center justify-between gap-3">
      <dt className="text-slate-600 dark:text-slate-300">{label}</dt>
      <dd className="flex items-center gap-2 num font-medium text-slate-900 dark:text-slate-100">{value}<Badge tone={ok ? 'good' : 'bad'}>{ok ? 'OK' : 'Fail'}</Badge></dd>
    </div>
  );
}
