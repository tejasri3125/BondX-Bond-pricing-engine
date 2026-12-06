import { useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, Line, LineChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Button, Card, DataTable, Empty, ErrorBanner, PageHeader, Spinner, Stat, StatGrid } from '../components/ui';
import { ChartTooltip, Legend, axisProps, useChartTheme } from '../components/charts';
import type { RouteKey } from '../components/Layout';
import { api } from '../lib/api';
import { fixed, grouped, num, pct, tenorLabel } from '../lib/format';
import type { PriceResponse, Scenario } from '../lib/types';
import { useAppState } from '../state/AppState';

const FINE_SHIFTS = Array.from({ length: 25 }, (_, i) => -300 + i * 25);

export function RiskPage({ onNavigate }: { onNavigate: (r: RouteKey) => void }) {
  const { request, result, setResult } = useAppState();
  const t = useChartTheme();
  const [detail, setDetail] = useState<PriceResponse | null>(null);
  const [curveRisk, setCurveRisk] = useState<PriceResponse | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  // Opened directly with nothing priced yet: price the current (default) instrument first.
  useEffect(() => {
    if (!result) api.price(request).then(setResult).catch(setError);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (!result) return;
    let cancelled = false;
    setBusy(true);
    setError(null);
    // Re-run the current bond with a fine scenario grid, and in curve mode for key-rate durations.
    const curveReq = request.mode === 'CURVE' ? null
      : api.price({ ...request, mode: 'CURVE', yield: undefined, cleanPrice: undefined, curve: { source: 'TREASURY' }, zSpread: '0' });
    Promise.all([api.price({ ...request, scenarioShiftsBp: FINE_SHIFTS }), curveReq])
      .then(([d, c]) => { if (!cancelled) { setDetail(d); setCurveRisk(c ?? d); } })
      .catch((e) => { if (!cancelled) setError(e); })
      .finally(() => { if (!cancelled) setBusy(false); });
    return () => { cancelled = true; };
  }, [request, result]);

  if (!result) {
    return (
      <div>
        <PageHeader title="Risk Analytics" description="Duration, convexity, DV01, scenario analysis and key-rate durations for the bond priced in the calculator." />
        <Card><Empty><span>No bond priced yet. <Button variant="secondary" className="ml-2" onClick={() => onNavigate('pricing')}>Go to pricing calculator</Button></span></Empty></Card>
      </div>
    );
  }
  const r = detail ?? result;
  const k = r.risk;
  const scen = r.scenarios ?? [];
  const krd = curveRisk?.keyRates;

  const priceYield = scen.map((s) => ({ shift: s.shiftBp, y: num(s.yield) * 100, full: num(s.fullRepriceDirty), lin: num(s.durationApprox), quad: num(s.durationConvexityApprox) }));
  const errors = scen.map((s) => ({ shift: s.shiftBp, lin: num(s.durationApprox) - num(s.fullRepriceDirty), quad: num(s.durationConvexityApprox) - num(s.fullRepriceDirty) }));

  return (
    <div className="space-y-5">
      <PageHeader title="Risk Analytics"
        description={`${r.id || 'Bond'} · settlement ${r.settlementDate} · yield ${pct(r.pricing.yield, 4)} · dirty ${fixed(r.pricing.dirtyPrice, 6)}`}
        actions={busy && <span className="text-xs text-slate-500"><Spinner /> recomputing</span>} />
      <ErrorBanner error={error} />

      <Card title="Interest-rate sensitivity" subtitle="Analytic derivatives of the price-yield function; effective measures use ±1bp full revaluation as an independent cross-check.">
        <StatGrid cols={4}>
          <Stat label="Macaulay duration" value={<span className="num">{fixed(k.macaulayDuration, 4)}</span>} sub="years, PV-weighted time" />
          <Stat label="Modified duration" value={<span className="num">{fixed(k.modifiedDuration, 4)}</span>} sub={k.effectiveDuration ? `effective ${fixed(k.effectiveDuration, 4)}` : undefined} />
          <Stat label="Convexity" value={<span className="num">{fixed(k.convexity, 3)}</span>} sub={k.effectiveConvexity ? `effective ${fixed(k.effectiveConvexity, 3)}` : undefined} />
          <Stat label="DV01" value={<span className="num">{fixed(k.dv01Per100, 6)}</span>} sub={`per 100 · position ${grouped(k.dv01Position)}`} />
          <Stat label="Yield elasticity of price" value={<span className="num">{fixed(k.yieldElasticity, 4)}</span>} sub="(dP/P) / (dy/y) = −D·y" />
          <Stat label="+100bp full reprice" value={<span className="num">{scenarioPct(scen, 100)}</span>} tone="neg" />
          <Stat label="−100bp full reprice" value={<span className="num">{scenarioPct(scen, -100)}</span>} tone="pos" />
          {krd && <Stat label="Curve (parallel) duration" value={<span className="num">{fixed(krd.parallelDuration, 4)}</span>} sub={`Σ KRD ${fixed(krd.sumOfKeyRates, 4)}`} />}
        </StatGrid>
      </Card>

      <div className="grid gap-5 2xl:grid-cols-2">
        <Card title="Price–yield relationship" subtitle="Full revaluation vs first- and second-order Taylor approximations"
          actions={<Legend items={[{ color: t.series[0], label: 'Full reprice' }, { color: t.series[2], label: 'Duration', dashed: true }, { color: t.series[1], label: 'Duration + convexity', dashed: true }]} />}>
          <div className="h-72">
            <ResponsiveContainer>
              <LineChart data={priceYield} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                <CartesianGrid stroke={t.grid} vertical={false} />
                <XAxis dataKey="shift" type="number" domain={['dataMin', 'dataMax']} {...axisProps(t)} tickFormatter={(v: number) => `${v > 0 ? '+' : ''}${v}`} label={{ value: 'yield shift (bp)', position: 'insideBottom', offset: -2, fill: t.tick, fontSize: 11 }} height={36} />
                <YAxis {...axisProps(t)} width={52} domain={['auto', 'auto']} tickFormatter={(v: number) => v.toFixed(1)} />
                <ReferenceLine x={0} stroke={t.axis} />
                <Tooltip content={({ active, payload }) => active && payload?.length ? (
                  <ChartTooltip title={`${payload[0].payload.shift > 0 ? '+' : ''}${payload[0].payload.shift} bp · y ${Number(payload[0].payload.y).toFixed(3)}%`} rows={[
                    { color: t.series[0], label: 'Full', value: Number(payload[0].payload.full).toFixed(4) },
                    { color: t.series[2], label: 'Duration', value: Number(payload[0].payload.lin).toFixed(4) },
                    { color: t.series[1], label: 'Dur + conv', value: Number(payload[0].payload.quad).toFixed(4) }]} />) : null} />
                <Line dataKey="full" stroke={t.series[0]} strokeWidth={2} dot={false} isAnimationActive={false} />
                <Line dataKey="lin" stroke={t.series[2]} strokeWidth={2} strokeDasharray="5 4" dot={false} isAnimationActive={false} />
                <Line dataKey="quad" stroke={t.series[1]} strokeWidth={2} strokeDasharray="2 3" dot={false} isAnimationActive={false} />
              </LineChart>
            </ResponsiveContainer>
          </div>
        </Card>
        <Card title="Approximation error" subtitle="Approximate minus full dirty price (per 100). Convexity removes most of the duration error."
          actions={<Legend items={[{ color: t.series[2], label: 'Duration' }, { color: t.series[1], label: 'Duration + convexity' }]} />}>
          <div className="h-72">
            <ResponsiveContainer>
              <LineChart data={errors} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                <CartesianGrid stroke={t.grid} vertical={false} />
                <XAxis dataKey="shift" type="number" domain={['dataMin', 'dataMax']} {...axisProps(t)} height={36} label={{ value: 'yield shift (bp)', position: 'insideBottom', offset: -2, fill: t.tick, fontSize: 11 }} />
                <YAxis {...axisProps(t)} width={52} tickFormatter={(v: number) => v.toFixed(2)} />
                <ReferenceLine y={0} stroke={t.axis} />
                <Tooltip content={({ active, payload }) => active && payload?.length ? (
                  <ChartTooltip title={`${payload[0].payload.shift} bp`} rows={[
                    { color: t.series[2], label: 'Duration error', value: Number(payload[0].payload.lin).toFixed(5) },
                    { color: t.series[1], label: 'Dur + conv error', value: Number(payload[0].payload.quad).toFixed(5) }]} />) : null} />
                <Line dataKey="lin" stroke={t.series[2]} strokeWidth={2} dot={false} isAnimationActive={false} />
                <Line dataKey="quad" stroke={t.series[1]} strokeWidth={2} dot={false} isAnimationActive={false} />
              </LineChart>
            </ResponsiveContainer>
          </div>
        </Card>
      </div>

      <Card title="Key-rate durations" subtitle={krd ? `Each Treasury par quote bumped ±1bp, curve re-bootstrapped, bond repriced at constant z-spread (curve ${krd.curveDate}).` : 'Available when the bond settles within the Treasury data range.'}>
        {!krd ? <Empty>{busy ? 'Computing…' : 'Key-rate durations unavailable for this bond.'}</Empty> : (
          <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_340px]">
            <div className="h-64">
              <ResponsiveContainer>
                <BarChart data={krd.rates.map((x) => ({ tenor: tenorLabel(x.tenorYears), krd: num(x.duration), dv01: num(x.dv01Per100) }))} margin={{ top: 4, right: 8, left: 0, bottom: 0 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="tenor" {...axisProps(t)} interval={0} />
                  <YAxis {...axisProps(t)} width={44} tickFormatter={(v: number) => v.toFixed(1)} />
                  <ReferenceLine y={0} stroke={t.axis} />
                  <Tooltip cursor={{ fill: t.grid, opacity: 0.5 }} content={({ active, payload }) => active && payload?.length ? (
                    <ChartTooltip title={String(payload[0].payload.tenor)} rows={[{ color: t.series[0], label: 'KRD', value: Number(payload[0].payload.krd).toFixed(4) }, { label: 'DV01 / 100', value: Number(payload[0].payload.dv01).toFixed(6) }]} />) : null} />
                  <Bar dataKey="krd" fill={t.series[0]} radius={[3, 3, 0, 0]} maxBarSize={28} isAnimationActive={false} />
                </BarChart>
              </ResponsiveContainer>
            </div>
            <DataTable rows={krd.rates} rowKey={(x) => x.tenorYears} maxHeight={256} caption="Key-rate durations"
              columns={[
                { key: 't', label: 'Tenor', render: (x) => tenorLabel(x.tenorYears) },
                { key: 'd', label: 'KRD', align: 'right', render: (x) => fixed(x.duration, 4) },
                { key: 'v', label: 'DV01 / 100', align: 'right', render: (x) => fixed(x.dv01Per100, 6) },
              ]} />
          </div>
        )}
      </Card>

      <Card title="Scenario table">
        <DataTable<Scenario> rows={scen} rowKey={(s) => s.shiftBp} caption="Parallel yield scenarios"
          columns={[
            { key: 's', label: 'Shift', align: 'right', render: (s) => `${s.shiftBp > 0 ? '+' : ''}${s.shiftBp} bp` },
            { key: 'y', label: 'Yield', align: 'right', render: (s) => pct(s.yield, 4) },
            { key: 'f', label: 'Full reprice', align: 'right', render: (s) => fixed(s.fullRepriceDirty, 6) },
            { key: 'l', label: 'Duration approx', align: 'right', render: (s) => fixed(s.durationApprox, 6) },
            { key: 'q', label: 'Dur + conv approx', align: 'right', render: (s) => fixed(s.durationConvexityApprox, 6) },
            { key: 'p', label: 'Δ price %', align: 'right', render: (s) => `${fixed(s.pctChange, 4)}%` },
          ]} />
      </Card>
    </div>
  );
}

function scenarioPct(s: Scenario[], bpShift: number) {
  const x = s.find((v) => v.shiftBp === bpShift);
  return x ? `${num(x.pctChange) > 0 ? '+' : ''}${fixed(x.pctChange, 3)}%` : '—';
}
