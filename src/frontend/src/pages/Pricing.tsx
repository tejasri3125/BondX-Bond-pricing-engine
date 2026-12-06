import { useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Badge, Button, Card, DataTable, Empty, ErrorBanner, Field, Input, PageHeader, Segmented, Select, Spinner, Stat, StatGrid } from '../components/ui';
import { ChartTooltip, Legend, axisProps, useChartTheme } from '../components/charts';
import type { RouteKey } from '../components/Layout';
import { api } from '../lib/api';
import { fixed, grouped, num, pct, bp } from '../lib/format';
import { OPTIONS, PRESETS } from '../lib/presets';
import type { CashFlowRow, Mode, PriceRequest, TermSheet } from '../lib/types';
import { useAppState } from '../state/AppState';
import { download, toCsv } from '../lib/csv';

export function PricingPage({ onNavigate }: { onNavigate: (r: RouteKey) => void }) {
  const { request, setRequest, result, setResult } = useAppState();
  const [form, setForm] = useState<PriceRequest>(request);
  const [preset, setPreset] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const ts = form.termSheet;

  const setTs = (patch: Partial<TermSheet>) => setForm((f) => ({ ...f, termSheet: { ...f.termSheet, ...patch } }));
  const set = (patch: Partial<PriceRequest>) => setForm((f) => ({ ...f, ...patch }));

  async function run(req: PriceRequest = form) {
    setBusy(true);
    setError(null);
    try {
      const clean: PriceRequest = {
        ...req,
        termSheet: { ...req.termSheet, firstCouponDate: req.termSheet.firstCouponDate || undefined, penultimateCouponDate: req.termSheet.penultimateCouponDate || undefined },
        yield: req.mode === 'YIELD' ? req.yield : undefined,
        cleanPrice: req.mode === 'PRICE' ? req.cleanPrice : undefined,
        curve: req.mode === 'CURVE' ? (req.curve ?? { source: 'TREASURY' }) : undefined,
        zSpread: req.mode === 'CURVE' ? (req.zSpread || '0') : undefined,
      };
      const r = await api.price(clean);
      setResult(r);
      setRequest(clean);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }

  function applyPreset(key: string) {
    setPreset(key);
    const p = PRESETS.find((x) => x.key === key);
    if (p) { setForm(p.request); void run(p.request); }
  }

  // First visit: price the default instrument (a real Treasury off the latest curve) so the page opens with results.
  useEffect(() => {
    if (!result) void run(request);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const presetNote = PRESETS.find((p) => p.key === preset)?.note;

  return (
    <div>
      <PageHeader title="Bond Pricing Calculator"
        description="Price from yield, solve yield from clean price, or discount off the real U.S. Treasury curve with a z-spread. Every figure is computed by the engine in 34-digit decimal arithmetic."
        actions={result && <Button variant="secondary" onClick={() => onNavigate('risk')}>Open risk analytics →</Button>} />

      <div className="grid gap-5 xl:grid-cols-[400px_minmax(0,1fr)]">
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); void run(); }}>
          <Card title="Instrument">
            <div className="space-y-3">
              <Field label="Load instrument" hint={presetNote}>
                <Select value={preset} onChange={(e) => applyPreset(e.target.value)}
                  options={[{ value: '', label: 'Choose a real Treasury or a template…' }, ...PRESETS.map((p) => ({ value: p.key, label: p.label }))]} />
              </Field>
              <div className="grid grid-cols-2 gap-3">
                <Field label="Identifier"><Input value={ts.id ?? ''} onChange={(e) => setTs({ id: e.target.value })} /></Field>
                <Field label="Type"><Select value={ts.bondType} onChange={(e) => setTs({ bondType: e.target.value as TermSheet['bondType'], couponRate: e.target.value === 'ZERO' ? '0' : ts.couponRate })} options={OPTIONS.bondType} /></Field>
                <Field label="Face value"><Input inputMode="decimal" value={ts.faceValue} onChange={(e) => setTs({ faceValue: e.target.value })} /></Field>
                <Field label="Coupon (decimal)" hint={ts.bondType === 'FIXED' ? `= ${pct(ts.couponRate || '0', 3)}` : undefined}>
                  <Input inputMode="decimal" disabled={ts.bondType === 'ZERO'} value={ts.couponRate} onChange={(e) => setTs({ couponRate: e.target.value })} />
                </Field>
                <Field label="Dated / issue"><Input type="date" value={ts.datedDate} onChange={(e) => setTs({ datedDate: e.target.value })} /></Field>
                <Field label="Maturity"><Input type="date" value={ts.maturityDate} onChange={(e) => setTs({ maturityDate: e.target.value })} /></Field>
                <Field label="Redemption (per 100)"><Input inputMode="decimal" value={ts.redemptionPct} onChange={(e) => setTs({ redemptionPct: e.target.value })} /></Field>
                <Field label="Ex-coupon days"><Input type="number" min={0} max={31} value={ts.exCouponDays} onChange={(e) => setTs({ exCouponDays: Number(e.target.value) })} /></Field>
              </div>
            </div>
          </Card>

          <Card title="Conventions">
            <div className="grid grid-cols-2 gap-3">
              <Field label={ts.bondType === 'ZERO' ? 'Compounding' : 'Coupon frequency'}><Select value={ts.frequency} onChange={(e) => setTs({ frequency: e.target.value as TermSheet['frequency'] })} options={OPTIONS.frequency} /></Field>
              <Field label="Day count"><Select value={ts.dayCount} onChange={(e) => setTs({ dayCount: e.target.value })} options={OPTIONS.dayCount} /></Field>
              <Field label="Business day"><Select value={ts.businessDayConvention} onChange={(e) => setTs({ businessDayConvention: e.target.value })} options={OPTIONS.businessDayConvention} /></Field>
              <Field label="Stub"><Select value={ts.stubType} onChange={(e) => setTs({ stubType: e.target.value })} options={OPTIONS.stubType} /></Field>
              <Field label="First coupon (optional)"><Input type="date" value={ts.firstCouponDate ?? ''} onChange={(e) => setTs({ firstCouponDate: e.target.value })} /></Field>
              <Field label="Penultimate coupon"><Input type="date" value={ts.penultimateCouponDate ?? ''} onChange={(e) => setTs({ penultimateCouponDate: e.target.value })} /></Field>
              <div className="col-span-2"><Field label="Yield convention"><Select value={ts.yieldConvention} onChange={(e) => setTs({ yieldConvention: e.target.value })} options={OPTIONS.yieldConvention} /></Field></div>
              <label className="col-span-2 flex items-center gap-2 text-[13px] text-slate-700 dark:text-slate-300">
                <input type="checkbox" checked={ts.endOfMonth} onChange={(e) => setTs({ endOfMonth: e.target.checked })} className="accent-emerald-600" />
                End-of-month roll rule
              </label>
            </div>
          </Card>

          <Card title="Pricing input">
            <div className="space-y-3">
              <Segmented<Mode> value={form.mode} onChange={(m) => set({ mode: m })}
                options={[{ value: 'YIELD', label: 'Yield → Price' }, { value: 'PRICE', label: 'Price → Yield' }, { value: 'CURVE', label: 'Curve → Price' }]} />
              <div className="grid grid-cols-2 gap-3">
                <Field label="Settlement date"><Input type="date" value={form.settlementDate} onChange={(e) => set({ settlementDate: e.target.value })} /></Field>
                {form.mode === 'YIELD' && <Field label="Yield (decimal)" hint={form.yield ? `= ${pct(form.yield, 4)}` : undefined}><Input inputMode="decimal" value={form.yield ?? ''} onChange={(e) => set({ yield: e.target.value })} /></Field>}
                {form.mode === 'PRICE' && <Field label="Clean price (per 100)"><Input inputMode="decimal" value={form.cleanPrice ?? ''} onChange={(e) => set({ cleanPrice: e.target.value })} /></Field>}
                {form.mode === 'CURVE' && <Field label="Z-spread (decimal)" hint={form.zSpread ? `= ${bp(form.zSpread)}` : 'UST par curve, latest date ≤ settlement'}><Input inputMode="decimal" value={form.zSpread ?? ''} onChange={(e) => set({ zSpread: e.target.value })} /></Field>}
              </div>
              <Button type="submit" disabled={busy} className="w-full">{busy ? <><Spinner /> Pricing…</> : 'Price bond'}</Button>
            </div>
          </Card>
        </form>

        <div className="min-w-0 space-y-5">
          <ErrorBanner error={error} />
          {!result ? <Card><Empty>Load an instrument or fill in the term sheet, then press <b className="ml-1">Price bond</b>.</Empty></Card> : <Results />}
        </div>
      </div>
    </div>
  );
}

function Results() {
  const { result: r } = useAppState();
  const t = useChartTheme();
  if (!r) return null;
  const p = r.pricing;
  const flows = r.cashFlows ?? [];
  const coupons = flows.filter((f) => f.type === 'COUPON');
  const principal = flows.find((f) => f.type === 'PRINCIPAL');
  const chartData = coupons.map((f) => ({ date: f.paymentDate, nominal: num(f.amountPer100), pv: num(f.presentValue) }));

  return (
    <>
      <Card title={<span className="flex items-center gap-2">{r.id || 'Bond'} <Badge tone="info">{r.mode}</Badge>{p.exCoupon && <Badge>Ex-coupon</Badge>}</span>}
        subtitle={`Settlement ${r.settlementDate}${r.diagnostics.curveDate ? ` · Treasury curve ${r.diagnostics.curveDate}` : ''} · solver ${r.diagnostics.solverMethod}${r.diagnostics.solverIterations ? ` (${r.diagnostics.solverIterations} it.)` : ''} · ${r.diagnostics.computeMicros.toLocaleString()} µs`}>
        <StatGrid cols={5}>
          <Stat label="Clean price" value={<span className="num">{fixed(p.cleanPrice, 6)}</span>} sub="per 100 face" />
          <Stat label="Dirty price" value={<span className="num">{fixed(p.dirtyPrice, 6)}</span>} sub="clean + accrued" />
          <Stat label="Accrued interest" value={<span className="num">{fixed(p.accruedInterest, 6)}</span>} sub={`${p.accruedDays} days`} tone={num(p.accruedInterest) < 0 ? 'neg' : undefined} />
          <Stat label="Yield to maturity" value={<span className="num">{pct(p.yield, 4)}</span>} sub={r.mode === 'CURVE' ? 'equivalent yield' : 'bond convention'} />
          {p.zSpread !== undefined ? <Stat label="Z-spread" value={<span className="num">{bp(p.zSpread)}</span>} sub="over UST curve" />
            : <Stat label="Modified duration" value={<span className="num">{fixed(r.risk.modifiedDuration, 4)}</span>} sub="years" />}
        </StatGrid>
        <div className="mt-5 grid gap-4 border-t border-slate-200 pt-4 sm:grid-cols-3 dark:border-slate-800">
          <Stat label="Settlement amount" value={<span className="num text-base">{grouped(p.settlementAmount)}</span>} sub={`face ${grouped(p.faceValue, 0)}`} />
          <Stat label="Principal" value={<span className="num text-base">{grouped(p.principalAmount)}</span>} />
          <Stat label="Accrued amount" value={<span className="num text-base">{grouped(p.accruedAmount)}</span>} />
        </div>
      </Card>

      <div className="grid gap-5 2xl:grid-cols-2">
        <Card title="Coupon cash flows" subtitle={principal ? `Plus redemption of ${fixed(principal.amountPer100, 4)} per 100 on ${principal.paymentDate} (PV ${fixed(principal.presentValue, 4)}), omitted from the chart so coupons stay readable` : undefined}
          actions={<Legend items={[{ color: t.series[0], label: 'Nominal per 100' }, { color: t.series[1], label: 'Present value' }]} />}>
          {chartData.length === 0 ? <Empty>Zero-coupon bond: a single redemption flow.</Empty> : (
            <div className="h-64">
              <ResponsiveContainer>
                <BarChart data={chartData} barGap={2} margin={{ top: 4, right: 8, left: 0, bottom: 0 }}>
                  <CartesianGrid stroke={t.grid} vertical={false} />
                  <XAxis dataKey="date" {...axisProps(t)} minTickGap={28} tickFormatter={(d: string) => d.slice(0, 7)} />
                  <YAxis {...axisProps(t)} width={48} tickFormatter={(v: number) => v.toFixed(2)} />
                  <Tooltip cursor={{ fill: t.grid, opacity: 0.5 }} content={({ active, payload }) => active && payload?.length ? (
                    <ChartTooltip title={String(payload[0].payload.date)} rows={[
                      { color: t.series[0], label: 'Nominal', value: Number(payload[0].payload.nominal).toFixed(6) },
                      { color: t.series[1], label: 'PV', value: Number(payload[0].payload.pv).toFixed(6) }]} />) : null} />
                  <Bar dataKey="nominal" fill={t.series[0]} radius={[3, 3, 0, 0]} maxBarSize={14} isAnimationActive={false} />
                  <Bar dataKey="pv" fill={t.series[1]} radius={[3, 3, 0, 0]} maxBarSize={14} isAnimationActive={false} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </Card>
        <Card title="Schedule">
          <StatGrid cols={3}>
            <Stat label="Periods" value={r.schedule.totalPeriods} sub={`${r.schedule.regularPeriods} regular`} />
            <Stat label="First period" value={r.schedule.firstPeriodRegular ? 'Regular' : 'Stub'} />
            <Stat label="Last period" value={r.schedule.lastPeriodRegular ? 'Regular' : 'Stub'} />
            <Stat label="Previous coupon" value={<span className="num text-base">{r.schedule.previousCouponDate}</span>} />
            <Stat label="Next coupon" value={<span className="num text-base">{r.schedule.nextCouponDate}</span>} />
            <Stat label="Remaining flows" value={r.schedule.remainingFlows} />
          </StatGrid>
          <p className="mt-4 text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">{r.diagnostics.roundingPolicy}</p>
        </Card>
      </div>

      <Card title="Cash-flow schedule" subtitle="Accrual dates are unadjusted; payment dates follow the business-day convention. t = time in coupon periods (yield discounting), years = ACT/365F (curve discounting)."
        actions={<Button variant="secondary" onClick={() => download(`${r.id || 'bond'}_cashflows.csv`, toCsv(flows, ['index', 'type', 'accrualStart', 'accrualEnd', 'paymentDate', 'amountPer100', 'amount', 'periods', 'years', 'discountFactor', 'presentValue']))}>Export CSV</Button>}>
        <DataTable<CashFlowRow> rows={flows} rowKey={(f) => `${f.index}`} caption="Cash flows"
          columns={[
            { key: 'i', label: '#', render: (f) => f.index + 1 },
            { key: 'type', label: 'Type', render: (f) => <Badge tone={f.type === 'PRINCIPAL' ? 'info' : 'neutral'}>{f.type === 'PRINCIPAL' ? 'Principal' : 'Coupon'}</Badge> },
            { key: 'acc', label: 'Accrual period', render: (f) => <span className="num">{f.accrualStart} → {f.accrualEnd}</span> },
            { key: 'pay', label: 'Payment', render: (f) => <span className="num">{f.paymentDate}</span> },
            { key: 'amt', label: 'Per 100', align: 'right', render: (f) => fixed(f.amountPer100, 6) },
            { key: 'cash', label: 'Amount', align: 'right', render: (f) => grouped(f.amount) },
            { key: 't', label: 't (periods)', align: 'right', render: (f) => fixed(f.periods, 4) },
            { key: 'y', label: 'Years', align: 'right', render: (f) => fixed(f.years, 4) },
            { key: 'df', label: 'Discount factor', align: 'right', render: (f) => fixed(f.discountFactor, 10) },
            { key: 'pv', label: 'PV per 100', align: 'right', render: (f) => fixed(f.presentValue, 6) },
          ]} />
      </Card>
    </>
  );
}
