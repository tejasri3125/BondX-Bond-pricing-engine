import { useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Badge, Button, Card, DataTable, Empty, ErrorBanner, Field, Input, PageHeader, Spinner, Stat, StatGrid } from '../components/ui';
import { ChartTooltip, Legend, axisProps, useChartTheme } from '../components/charts';
import { api } from '../lib/api';
import { fmtInt, fmtMicros } from '../lib/format';
import type { BenchmarkReport } from '../lib/types';

interface CiBarProps { x: number; y: number; width: number; height: number; payload: { ops: number; lo: number; hi: number } }

/** Bar with a 95% CI whisker. The bar spans 0..ops, so height/ops is the exact pixel scale of the value axis. */
function CiBar({ x, y, width, height, payload, fill, whisker }: CiBarProps & { fill: string; whisker: string }) {
  const k = payload.ops > 0 ? height / payload.ops : 0;
  const base = y + height;
  const yHi = base - payload.hi * k;
  const yLo = base - payload.lo * k;
  const cx = x + width / 2;
  return (
    <g>
      <path d={`M${x},${base}V${y + 4}q0,-4 4,-4H${x + width - 4}q4,0 4,4V${base}Z`} fill={fill} />
      <path d={`M${cx},${yHi}V${yLo}M${cx - 6},${yHi}H${cx + 6}M${cx - 6},${yLo}H${cx + 6}`} stroke={whisker} strokeWidth={1.5} fill="none" />
    </g>
  );
}

export function BenchmarkPage() {
  const t = useChartTheme();
  const [report, setReport] = useState<BenchmarkReport>();
  const [recorded, setRecorded] = useState(false);
  const [size, setSize] = useState('1000');
  const [trials, setTrials] = useState('3');
  const [busy, setBusy] = useState(false);
  const [loaded, setLoaded] = useState(false);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    // Prefer a run made by this server; otherwise show the recorded command-line run shipped with the build.
    api.latestBenchmark()
      .then(async (live) => {
        if (live) { setReport(live); return; }
        const rec = await api.recordedBenchmark();
        if (rec) { setReport(rec); setRecorded(true); }
      })
      .catch(setError).finally(() => setLoaded(true));
  }, []);

  async function run() {
    setBusy(true);
    setError(null);
    try {
      setReport(await api.benchmark({ portfolioSize: Number(size), trials: Number(trials), warmupPasses: 1 }));
      setRecorded(false);
    } catch (e) { setError(e); } finally { setBusy(false); }
  }

  const r = report;
  const scaling = (r?.scaling ?? []).map((s) => ({ threads: `${s.threads}`, ops: s.meanOpsPerSec, lo: s.ci95Low, hi: s.ci95High, speedup: s.speedup, eff: s.efficiency }));
  const latency = (r?.latency ?? []).map((l) => ({ w: l.workload, p50: l.p50Micros, p99: l.p99Micros }));

  return (
    <div className="space-y-5">
      <PageHeader title="Performance Benchmarks"
        description="Run benchmark measures this server live. Until you do, the page shows the recorded command-line run (scripts/benchmark, larger defaults), clearly labelled as recorded."
        actions={<>
          <div className="w-28"><Field label="Bonds"><Input type="number" min={100} max={20000} value={size} onChange={(e) => setSize(e.target.value)} /></Field></div>
          <div className="w-20"><Field label="Trials"><Input type="number" min={1} max={20} value={trials} onChange={(e) => setTrials(e.target.value)} /></Field></div>
          <Button onClick={() => void run()} disabled={busy} className="self-end">{busy ? <><Spinner /> Running…</> : 'Run benchmark'}</Button>
        </>} />
      <ErrorBanner error={error} />

      {!r ? <Card><Empty>{loaded ? 'No benchmark has been run yet. Run one here, or use the command-line benchmark.' : 'Loading…'}</Empty></Card> : <>
        {recorded && (
          <div role="note" className="rounded-md border border-slate-300 bg-white px-3 py-2 text-[13px] text-slate-700 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200">
            <span className="font-semibold">Recorded run, not this server.</span> These are the submitted results from <span className="font-mono text-xs">benchmarks/results/latest.json</span>, measured on the machine listed below. Press <span className="font-medium">Run benchmark</span> to measure this server live.
          </div>
        )}
        <Card title={recorded ? "Run summary · recorded" : "Run summary · this server"} subtitle={`${r.environment.timestampUtc} · seed ${r.environment.seed} · ${fmtInt(r.totalMillis)} ms total`}>
          <StatGrid cols={5}>
            <Stat label="Portfolio" value={fmtInt(r.config.portfolioSize)} sub={`${r.config.trials} trials · ${r.config.warmupPasses} warm-up`} />
            <Stat label="Peak throughput" value={`${fmtInt(Math.max(...r.scaling.map((s) => s.meanOpsPerSec)))}/s`} sub="bonds priced + full risk" />
            <Stat label="Determinism" value={r.deterministicAcrossThreadCounts ? <Badge tone="good">Identical</Badge> : <Badge tone="bad">Differs</Badge>} sub="same SHA-256 at all thread counts" />
            <Stat label="Ablation speedup" value={`${r.ablation.speedup.toFixed(2)}×`} sub={r.ablation.resultsAgree ? 'results agree' : `max diff ${r.ablation.maxAbsDifference}`} />
            <Stat label="Batch errors" value={r.batchErrors} tone={r.batchErrors ? 'neg' : undefined} />
          </StatGrid>
          <div className="mt-4 border-t border-slate-200 pt-3 text-xs text-slate-500 dark:border-slate-800 dark:text-slate-400">
            {r.environment.javaVersion} · {r.environment.jvm} · {r.environment.os} ({r.environment.arch}) · {r.environment.availableProcessors} logical CPUs · max heap {fmtInt(r.environment.maxHeapMb)} MB
          </div>
        </Card>

        <div className="grid gap-5 2xl:grid-cols-2">
          <Card title="Throughput vs threads" subtitle="Bonds per second by thread count: mean of trials, whiskers = 95% confidence interval (Student-t)">
            <div className="h-64">
              <ResponsiveContainer>
                <BarChart data={scaling} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="threads" {...axisProps(t)} tickFormatter={(v: string) => `${v} thr`} />
                  <YAxis {...axisProps(t)} width={56} domain={[0, Math.max(0, ...scaling.map((s) => s.hi)) * 1.05]} tickFormatter={(v: number) => fmtInt(v)} />
                  <Tooltip cursor={{ fill: t.grid, opacity: 0.5 }} content={({ active, payload }) => active && payload?.length ? (
                    <ChartTooltip title={`${payload[0].payload.threads} threads`} rows={[
                      { color: t.series[0], label: 'Mean ops/s', value: fmtInt(payload[0].payload.ops) },
                      { label: 'Speedup', value: `${Number(payload[0].payload.speedup).toFixed(2)}×` },
                      { label: 'Efficiency', value: `${(Number(payload[0].payload.eff) * 100).toFixed(0)}%` }]} />) : null} />
                  <Bar dataKey="ops" fill={t.series[0]} maxBarSize={48} isAnimationActive={false}
                    shape={(p: unknown) => <CiBar {...(p as CiBarProps)} fill={t.series[0]} whisker={t.text} />} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          </Card>
          <Card title="Single-bond latency" subtitle="Per-call wall time, sequential"
            actions={<Legend items={[{ color: t.series[0], label: 'p50' }, { color: t.series[2], label: 'p99' }]} />}>
            <div className="h-64">
              <ResponsiveContainer>
                <BarChart data={latency} barGap={2} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="w" {...axisProps(t)} interval={0} tick={{ fill: t.tick, fontSize: 10 }} />
                  <YAxis {...axisProps(t)} width={56} tickFormatter={(v: number) => fmtMicros(v)} />
                  <Tooltip cursor={{ fill: t.grid, opacity: 0.5 }} content={({ active, payload }) => active && payload?.length ? (
                    <ChartTooltip title={String(payload[0].payload.w)} rows={[
                      { color: t.series[0], label: 'p50', value: fmtMicros(payload[0].payload.p50) },
                      { color: t.series[2], label: 'p99', value: fmtMicros(payload[0].payload.p99) }]} />) : null} />
                  <Bar dataKey="p50" fill={t.series[0]} radius={[4, 4, 0, 0]} maxBarSize={28} isAnimationActive={false} />
                  <Bar dataKey="p99" fill={t.series[2]} radius={[4, 4, 0, 0]} maxBarSize={28} isAnimationActive={false} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          </Card>
        </div>

        <div className="grid gap-5 2xl:grid-cols-2">
          <Card title="Latency percentiles">
            <DataTable rows={r.latency} rowKey={(l) => l.workload} caption="Latency percentiles"
              columns={[
                { key: 'w', label: 'Workload', render: (l) => l.workload },
                { key: 'n', label: 'Samples', align: 'right', render: (l) => fmtInt(l.samples) },
                { key: 'p50', label: 'p50', align: 'right', render: (l) => fmtMicros(l.p50Micros) },
                { key: 'p90', label: 'p90', align: 'right', render: (l) => fmtMicros(l.p90Micros) },
                { key: 'p99', label: 'p99', align: 'right', render: (l) => fmtMicros(l.p99Micros) },
                { key: 'p999', label: 'p99.9', align: 'right', render: (l) => fmtMicros(l.p999Micros) },
                { key: 'max', label: 'Max', align: 'right', render: (l) => fmtMicros(l.maxMicros) },
              ]} />
          </Card>
          <Card title="Scaling detail">
            <DataTable rows={r.scaling} rowKey={(s) => s.threads} caption="Scaling"
              columns={[
                { key: 't', label: 'Threads', align: 'right', render: (s) => s.threads },
                { key: 'm', label: 'Mean ops/s', align: 'right', render: (s) => fmtInt(s.meanOpsPerSec) },
                { key: 'ci', label: '95% CI', align: 'right', render: (s) => `${fmtInt(s.ci95Low)} – ${fmtInt(s.ci95High)}` },
                { key: 'sp', label: 'Speedup', align: 'right', render: (s) => `${s.speedup.toFixed(2)}×` },
                { key: 'e', label: 'Efficiency', align: 'right', render: (s) => `${(s.efficiency * 100).toFixed(0)}%` },
                { key: 'h', label: 'Result hash', render: (s) => <span className="font-mono text-[11px]" title={s.resultHash}>{s.resultHash.slice(0, 12)}…</span> },
              ]} />
          </Card>
        </div>

        <Card title="Ablation: incremental discount factors" subtitle={`${fmtInt(r.ablation.bonds)} bonds, ${fmtInt(r.ablation.flowsTotal)} cash flows. Naive = one BigDecimal power per flow; optimised = one fractional power per bond, then a multiply per period.`}>
          <StatGrid cols={4}>
            <Stat label="Naive" value={fmtMicros(r.ablation.naiveMicrosPerBond)} sub="per bond" />
            <Stat label="Optimised" value={fmtMicros(r.ablation.optimizedMicrosPerBond)} sub="per bond" />
            <Stat label="Speedup" value={`${r.ablation.speedup.toFixed(2)}×`} tone="pos" />
            <Stat label="Max |difference|" value={<span className="num text-base">{r.ablation.maxAbsDifference}</span>} sub={r.ablation.resultsAgree ? 'within tolerance' : 'outside tolerance'} />
          </StatGrid>
          <p className="mt-4 text-xs leading-relaxed text-slate-500 dark:text-slate-400">{r.methodology}</p>
        </Card>
      </>}
    </div>
  );
}
