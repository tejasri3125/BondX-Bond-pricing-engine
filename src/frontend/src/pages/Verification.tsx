import { useEffect, useState } from 'react';
import { Badge, Button, Card, DataTable, Empty, ErrorBanner, Field, Input, PageHeader, Spinner, Stat, StatGrid } from '../components/ui';
import { api } from '../lib/api';
import { fixed, fmtInt } from '../lib/format';
import type { InvariantReport, ParityCase, ParityReport } from '../lib/types';

const INVARIANT_TEXT: Record<string, string> = {
  SCHEDULE_CONTIGUOUS: 'Coupon periods tile [dated, maturity] with no gaps or overlaps',
  PRINCIPAL_CONSERVED: 'Exactly one redemption flow, equal to the redemption amount, on the maturity payment date',
  DIRTY_EQUALS_CLEAN_PLUS_ACCRUED: 'Displayed clean + accrued = displayed dirty exactly; internal residual < 1e-28',
  ACCRUED_BOUNDED: 'Accrued lies between 0 and one full coupon (negative only when ex-coupon)',
  PRICE_YIELD_ROUND_TRIP: 'price(yield(price(y))) recovers y within 1e-12',
  PRICE_DECREASING_IN_YIELD: 'Price strictly decreases as yield rises',
  CONVEXITY_POSITIVE: 'Second derivative of price with respect to yield is positive',
  DERIVATIVES_CONSISTENT: 'Analytic dP/dy and d²P/dy² agree with finite differences; Macaulay duration within [0, maturity]',
  DETERMINISTIC: 'Repricing the same input gives bit-identical output',
};

export function VerificationPage() {
  const [parity, setParity] = useState<ParityReport>();
  const [parityBusy, setParityBusy] = useState(true);
  const [inv, setInv] = useState<InvariantReport>();
  const [seed, setSeed] = useState(String(Math.floor(Date.now() / 1000)));
  const [count, setCount] = useState('500');
  const [invBusy, setInvBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    api.parity().then(setParity).catch(setError).finally(() => setParityBusy(false));
  }, []);

  async function runInvariants() {
    setInvBusy(true);
    setError(null);
    try { setInv(await api.invariants(Number(seed), Number(count))); } catch (e) { setError(e); } finally { setInvBusy(false); }
  }

  const cases = parity ? [...parity.mismatches, ...parity.sample] : [];

  return (
    <div className="space-y-5">
      <PageHeader title="Verification"
        description="Out-of-sample correctness evidence. Treasury parity reprices every auction in the published TreasuryDirect results from its term sheet and auction yield and compares with the officially published price; invariants are checked on randomly generated bonds from any seed you choose." />
      <ErrorBanner error={error} />

      <Card title={<span className="flex items-center gap-2">U.S. Treasury auction parity {parity && (parity.mismatches.length === 0 ? <Badge tone="good">All match</Badge> : <Badge tone="bad">{parity.mismatches.length} mismatches</Badge>)}</span>}
        subtitle="Coupon securities: price per 100 to 6 dp and accrued per 1,000 from yield, using the Treasury formula (31 CFR 356 App. B). Bills: price from the bank-discount rate. Exact match required, no tolerance.">
        {parityBusy ? <Empty><Spinner /> <span className="ml-2">Repricing auctions…</span></Empty> : !parity ? <Empty>Parity check unavailable.</Empty> : <>
          <StatGrid cols={4}>
            <Stat label="Notes & bonds: price" value={`${fmtInt(parity.couponPriceMatches)} / ${fmtInt(parity.couponCases)}`} tone={parity.couponPriceMatches === parity.couponCases ? 'pos' : 'neg'} />
            <Stat label="Notes & bonds: accrued" value={`${fmtInt(parity.couponAccruedMatches)} / ${fmtInt(parity.couponCases)}`} tone={parity.couponAccruedMatches === parity.couponCases ? 'pos' : 'neg'} />
            <Stat label="Bills: price" value={`${fmtInt(parity.billPriceMatches)} / ${fmtInt(parity.billCases)}`} tone={parity.billPriceMatches === parity.billCases ? 'pos' : 'neg'} />
            <Stat label="Max |price diff|" value={<span className="num">{parity.maxAbsPriceDiff}</span>} sub="per 100, after published rounding" />
          </StatGrid>
          <div className="mt-4">
            <DataTable<ParityCase> rows={cases} rowKey={(c, i) => `${c.cusip}-${c.issueDate}-${i}`} maxHeight={360} caption="Parity cases"
              rowClass={(c) => (!c.priceMatch || !c.accruedMatch ? 'bg-red-50/40 dark:bg-red-950/20' : '')}
              columns={[
                { key: 'c', label: 'CUSIP', render: (c) => <span className="font-mono text-xs">{c.cusip}</span> },
                { key: 'ty', label: 'Type', render: (c) => `${c.type} · ${c.term}` },
                { key: 'i', label: 'Issue', render: (c) => <span className="num">{c.issueDate}</span> },
                { key: 'm', label: 'Maturity', render: (c) => <span className="num">{c.maturityDate}</span> },
                { key: 'r', label: 'Input rate %', align: 'right', render: (c) => fixed(c.inputRatePct, 3) },
                { key: 'pp', label: 'Published', align: 'right', render: (c) => c.publishedPrice },
                { key: 'cp', label: 'Computed', align: 'right', render: (c) => c.computedPrice ?? '—' },
                { key: 'pa', label: 'Accr./1000 pub.', align: 'right', render: (c) => c.publishedAccruedPer1000 ?? '—' },
                { key: 'ca', label: 'Accr./1000 calc.', align: 'right', render: (c) => c.computedAccruedPer1000 ?? '—' },
                { key: 'ok', label: 'Result', render: (c) => <Badge tone={c.priceMatch && c.accruedMatch ? 'good' : 'bad'}>{c.priceMatch && c.accruedMatch ? 'Match' : c.error ?? 'Mismatch'}</Badge> },
              ]} />
            <p className="mt-2 text-[11px] text-slate-500 dark:text-slate-400">Showing all mismatches followed by a sample of matching cases. Source data: data/validation/ (TreasuryDirect auction results).</p>
          </div>
        </>}
      </Card>

      <Card title="Property-based invariant checks" subtitle="Random bonds across all conventions, day counts, stubs, frequencies and yield conventions. Same seed, same bonds; try new seeds to test out-of-sample."
        actions={<>
          <div className="w-36"><Field label="Seed"><Input inputMode="numeric" value={seed} onChange={(e) => setSeed(e.target.value.replace(/\D/g, ''))} /></Field></div>
          <div className="w-24"><Field label="Bonds"><Input type="number" min={1} max={5000} value={count} onChange={(e) => setCount(e.target.value)} /></Field></div>
          <Button className="self-end" onClick={() => void runInvariants()} disabled={invBusy || !seed}>{invBusy ? <><Spinner /> Checking…</> : 'Run checks'}</Button>
        </>}>
        {!inv ? <Empty>Choose a seed and run the checks.</Empty> : <>
          <StatGrid cols={4}>
            <Stat label="Result" value={inv.passed ? <Badge tone="good">Passed</Badge> : <Badge tone="bad">Failed</Badge>} />
            <Stat label="Checks" value={fmtInt(inv.totalChecks)} sub={`${fmtInt(inv.bonds)} bonds, seed ${inv.seed}`} />
            <Stat label="Failures" value={fmtInt(inv.failures.length)} tone={inv.failures.length ? 'neg' : 'pos'} />
            <Stat label="Elapsed" value={`${fmtInt(inv.elapsedMillis)} ms`} />
          </StatGrid>
          <div className="mt-4">
            <DataTable rows={Object.entries(inv.counts)} rowKey={([k]) => k} caption="Invariants"
              columns={[
                { key: 'n', label: 'Invariant', render: ([k]) => <span className="font-mono text-xs">{k}</span> },
                { key: 'd', label: 'Property', render: ([k]) => <span className="whitespace-normal text-xs">{INVARIANT_TEXT[k] ?? ''}</span> },
                { key: 'c', label: 'Checked', align: 'right', render: ([, v]) => fmtInt(v[0]) },
                { key: 'f', label: 'Failed', align: 'right', render: ([, v]) => fmtInt(v[1]) },
                { key: 's', label: '', render: ([, v]) => <Badge tone={v[1] === 0 ? 'good' : 'bad'}>{v[1] === 0 ? 'Pass' : 'Fail'}</Badge> },
              ]} />
          </div>
          {inv.failures.length > 0 && (
            <div className="mt-4">
              <DataTable rows={inv.failures.slice(0, 200)} rowKey={(_, i) => i} caption="Failures"
                columns={[
                  { key: 'i', label: 'Invariant', render: (f) => f.invariant },
                  { key: 'b', label: 'Bond', render: (f) => <span className="font-mono text-xs">{f.bondId}</span> },
                  { key: 'd', label: 'Detail', render: (f) => <span className="whitespace-normal text-xs">{f.detail}</span> },
                ]} />
            </div>
          )}
        </>}
      </Card>
    </div>
  );
}
