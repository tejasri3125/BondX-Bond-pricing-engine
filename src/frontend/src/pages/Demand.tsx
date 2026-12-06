import { useState } from 'react';
import { CartesianGrid, ComposedChart, Line, ReferenceLine, ResponsiveContainer, Scatter, Tooltip, XAxis, YAxis } from 'recharts';
import { Badge, Button, Card, DataTable, Empty, ErrorBanner, Field, Input, PageHeader, Spinner, Stat, StatGrid } from '../components/ui';
import { ChartTooltip, Legend, axisProps, useChartTheme } from '../components/charts';
import type { RouteKey } from '../components/Layout';
import { api } from '../lib/api';
import { parseBidLines } from '../lib/csv';
import { fixed, grouped, num, pct } from '../lib/format';
import type { Bid, DemandResult } from '../lib/types';
import { useAppState } from '../state/AppState';

export function DemandPage({ onNavigate }: { onNavigate: (r: RouteKey) => void }) {
  const t = useChartTheme();
  const { request, result: bond } = useAppState();
  const [text, setText] = useState('price,quantity\n');
  const [issueSize, setIssueSize] = useState('');
  const [linkBond, setLinkBond] = useState(true);
  const [isSample, setIsSample] = useState(false);
  const [res, setRes] = useState<DemandResult>();
  const [error, setError] = useState<unknown>(null);
  const [parseErrors, setParseErrors] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);

  async function loadSample() {
    setError(null);
    try {
      const bids = await api.sampleBids();
      setText('price,quantity\n' + bids.map((b) => `${b.price},${b.quantity}`).join('\n'));
      setIssueSize('1000');
      setIsSample(true);
      await analyze(bids, '1000');
    } catch (e) { setError(e); }
  }

  async function analyze(bidsIn?: Bid[], size = issueSize) {
    const parsed = bidsIn ? { bids: bidsIn, errors: [] } : parseBidLines(text);
    setParseErrors(parsed.errors);
    if (parsed.errors.length) return;
    setBusy(true);
    setError(null);
    try {
      setRes(await api.demand(parsed.bids, size, linkBond && bond ? request : undefined));
    } catch (e) { setError(e); } finally { setBusy(false); }
  }

  const reg = res?.regression;
  const curveData = (res?.curve ?? []).map((p) => ({ price: num(p.price), q: num(p.cumulativeQuantity) })).sort((a, b) => a.q - b.q);
  const logData = (res?.curve ?? []).map((p) => ({ lnQ: Math.log(num(p.cumulativeQuantity)), lnP: Math.log(num(p.price)) }));
  const fit = reg && logData.length > 1 ? (() => {
    const xs = logData.map((d) => d.lnP);
    const lo = Math.min(...xs), hi = Math.max(...xs);
    return [lo, hi].map((x) => ({ lnP: x, fit: reg.intercept + reg.elasticity * x }));
  })() : [];

  return (
    <div className="space-y-5">
      <PageHeader title="Price Elasticity of Demand"
        description="Builds the cumulative demand curve from an auction bid book, estimates elasticity (arc and log-log regression with a 95% confidence interval), clears the issue at a uniform price, and links demand to the bond's yield sensitivity." />
      <ErrorBanner error={error} />

      <div className="grid gap-5 xl:grid-cols-[360px_minmax(0,1fr)]">
        <Card title="Bid book">
          <div className="space-y-3">
            <Field label="Bids (price per 100, quantity)" hint="One bid per line. Comma, semicolon or tab separated. Paste from a spreadsheet.">
              <textarea value={text} onChange={(e) => { setText(e.target.value); setIsSample(false); }} rows={12}
                className="num w-full rounded-md border border-slate-300 bg-white p-2 text-[12.5px] text-slate-900 focus:border-navy-600 focus:outline-none dark:border-slate-700 dark:bg-slate-950 dark:text-slate-100" />
            </Field>
            {parseErrors.length > 0 && <ul className="text-xs text-red-700 dark:text-red-400">{parseErrors.slice(0, 5).map((e) => <li key={e}>{e}</li>)}</ul>}
            <Field label="Issue size (optional)" hint="Same units as quantity. Enables clearing and bid-to-cover."><Input inputMode="decimal" value={issueSize} onChange={(e) => setIssueSize(e.target.value)} /></Field>
            <label className="flex items-start gap-2 text-[13px] text-slate-700 dark:text-slate-300">
              <input type="checkbox" className="mt-0.5 accent-emerald-600" checked={linkBond} onChange={(e) => setLinkBond(e.target.checked)} disabled={!bond} />
              <span>Link to priced bond {bond ? <span className="text-slate-500">({bond.id || 'current'}, mod. dur. {fixed(bond.risk.modifiedDuration, 3)})</span> : <button type="button" className="text-emerald-700 underline dark:text-emerald-400" onClick={() => onNavigate('pricing')}>price a bond first</button>}</span>
            </label>
            <div className="flex gap-2">
              <Button onClick={() => void analyze()} disabled={busy} className="flex-1">{busy ? <><Spinner /> Analysing…</> : 'Analyse demand'}</Button>
              <Button variant="secondary" onClick={() => void loadSample()}>Load sample</Button>
            </div>
            <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
              The sample is a <b>synthetic, illustrative</b> bid book (see data/samples/README.md), not a real auction. Individual bidder data is not published for U.S. Treasury auctions.
            </p>
          </div>
        </Card>

        <div className="min-w-0 space-y-5">
          {!res ? <Card><Empty>Paste a bid book or load the sample, then analyse.</Empty></Card> : <>
            <Card title={<span className="flex items-center gap-2">Elasticity estimate {isSample && <Badge>Synthetic sample</Badge>}{reg && <Badge tone="info">{reg.classification}</Badge>}</span>}
              subtitle="ln Q = α + ε·ln P fitted by OLS on the cumulative demand points; t-statistic and CI from the Student-t distribution with n−2 degrees of freedom.">
              {!reg ? <Empty>At least three distinct price levels are needed for a regression.</Empty> : (
                <StatGrid cols={4}>
                  <Stat label="Elasticity ε" value={<span className="num">{reg.elasticity.toFixed(3)}</span>} sub={`95% CI [${reg.ci95Low.toFixed(2)}, ${reg.ci95High.toFixed(2)}]`} />
                  <Stat label="R²" value={<span className="num">{reg.rSquared.toFixed(4)}</span>} sub={`n = ${reg.observations}`} />
                  <Stat label="t-statistic" value={<span className="num">{reg.tStatistic.toFixed(2)}</span>} sub={`p = ${reg.pValue < 1e-4 ? reg.pValue.toExponential(2) : reg.pValue.toFixed(4)}`} />
                  <Stat label="Std. error" value={<span className="num">{reg.standardError.toFixed(4)}</span>} />
                </StatGrid>
              )}
              {(res.clearing || res.yieldLink) && (
                <div className="mt-5 grid gap-4 border-t border-slate-200 pt-4 sm:grid-cols-2 lg:grid-cols-4 dark:border-slate-800">
                  {res.clearing && <>
                    <Stat label="Clearing price" value={<span className="num">{fixed(res.clearing.clearingPrice, 4)}</span>} sub={res.clearing.fullySubscribed ? `marginal fill ${pct(res.clearing.marginalFillRatio, 2)}` : 'undersubscribed'} tone={res.clearing.fullySubscribed ? undefined : 'neg'} />
                    <Stat label="Bid-to-cover" value={<span className="num">{fixed(res.clearing.bidToCover, 3)}×</span>} sub={`demand ${grouped(res.clearing.totalDemand, 0)}`} />
                  </>}
                  {res.yieldLink && <>
                    <Stat label="Demand change per +1bp" value={<span className="num">{fixed(res.yieldLink.demandChangePctPerBp, 4)}%</span>} sub={`ε × (−D_mod) × 1bp, D = ${fixed(res.yieldLink.modifiedDuration, 3)}`} />
                    {res.yieldLink.yieldElasticityOfDemand && <Stat label="Yield elasticity of demand" value={<span className="num">{fixed(res.yieldLink.yieldElasticityOfDemand, 4)}</span>} sub="(dQ/Q)/(dy/y)" />}
                  </>}
                </div>
              )}
            </Card>

            <div className="grid gap-5 2xl:grid-cols-2">
              <Card title="Cumulative demand curve" subtitle="Quantity bid at or above each price"
                actions={<Legend items={[{ color: t.series[0], label: 'Demand' }, ...(res.clearing ? [{ color: t.series[2], label: 'Issue size', dashed: true }] : [])]} />}>
                <div className="h-72">
                  <ResponsiveContainer>
                    <ComposedChart data={curveData} margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                      <CartesianGrid stroke={t.grid} vertical={false} />
                      <XAxis dataKey="q" type="number" domain={[0, 'dataMax']} {...axisProps(t)} tickFormatter={(v: number) => v.toLocaleString()} />
                      <YAxis dataKey="price" type="number" domain={['auto', 'auto']} {...axisProps(t)} width={52} tickFormatter={(v: number) => v.toFixed(2)} />
                      {res.clearing && <ReferenceLine x={num(res.clearing.issueSize)} stroke={t.series[2]} strokeDasharray="5 4" strokeWidth={2} />}
                      <Tooltip content={({ active, payload }) => active && payload?.length ? (
                        <ChartTooltip title={`Price ${Number(payload[0].payload.price).toFixed(3)}`} rows={[{ color: t.series[0], label: 'Cumulative qty', value: Number(payload[0].payload.q).toLocaleString() }]} />) : null} />
                      <Line dataKey="price" type="stepBefore" stroke={t.series[0]} strokeWidth={2} dot={{ r: 3, fill: t.series[0], stroke: t.surface, strokeWidth: 2 }} isAnimationActive={false} />
                    </ComposedChart>
                  </ResponsiveContainer>
                </div>
              </Card>
              <Card title="Log-log fit" subtitle="Slope of the fitted line is the elasticity"
                actions={<Legend items={[{ color: t.series[0], label: 'Observed' }, ...(fit.length ? [{ color: t.series[1], label: 'OLS fit' }] : [])]} />}>
                <div className="h-72">
                  <ResponsiveContainer>
                    <ComposedChart margin={{ top: 4, right: 12, left: 0, bottom: 4 }}>
                      <CartesianGrid stroke={t.grid} vertical={false} />
                      <XAxis dataKey="lnP" type="number" domain={['auto', 'auto']} {...axisProps(t)} tickFormatter={(v: number) => v.toFixed(3)} label={{ value: 'ln P', position: 'insideBottomRight', offset: -2, fill: t.tick, fontSize: 11 }} />
                      <YAxis type="number" domain={['auto', 'auto']} {...axisProps(t)} width={48} tickFormatter={(v: number) => v.toFixed(2)} />
                      <Tooltip content={({ active, payload }) => active && payload?.length ? (
                        <ChartTooltip title={`ln P ${Number(payload[0].payload.lnP).toFixed(5)}`} rows={payload[0].payload.lnQ !== undefined
                          ? [{ color: t.series[0], label: 'ln Q', value: Number(payload[0].payload.lnQ).toFixed(4) }]
                          : [{ color: t.series[1], label: 'fitted ln Q', value: Number(payload[0].payload.fit).toFixed(4) }]} />) : null} />
                      <Scatter data={logData} dataKey="lnQ" fill={t.series[0]} stroke={t.surface} strokeWidth={2} isAnimationActive={false} />
                      {fit.length > 0 && <Line data={fit} dataKey="fit" stroke={t.series[1]} strokeWidth={2} dot={false} isAnimationActive={false} />}
                    </ComposedChart>
                  </ResponsiveContainer>
                </div>
              </Card>
            </div>

            <Card title="Demand schedule" subtitle={`Revenue-maximising point: price ${fixed(res.revenueMaximizingPoint.price, 4)}, quantity ${grouped(res.revenueMaximizingPoint.cumulativeQuantity, 0)}`}>
              <DataTable rows={res.curve} rowKey={(p) => p.price} caption="Demand schedule"
                columns={[
                  { key: 'p', label: 'Price', align: 'right', render: (p) => fixed(p.price, 4) },
                  { key: 'b', label: 'Bid qty', align: 'right', render: (p) => grouped(p.bidQuantity, 0) },
                  { key: 'c', label: 'Cumulative', align: 'right', render: (p) => grouped(p.cumulativeQuantity, 0) },
                  { key: 'r', label: 'Revenue', align: 'right', render: (p) => grouped(p.revenue, 2) },
                  { key: 'e', label: 'Arc elasticity to next', align: 'right', render: (p) => p.arcElasticityToNext ? fixed(p.arcElasticityToNext, 4) : '—' },
                ]} />
            </Card>
          </>}
        </div>
      </div>
    </div>
  );
}
