import type { PriceRequest, TermSheet } from './types';

const treasury = (id: string, coupon: string, dated: string, maturity: string): TermSheet => ({
  id, bondType: 'FIXED', faceValue: '1000000', couponRate: coupon, frequency: 'SEMI_ANNUAL', dayCount: 'ACT_ACT_ICMA',
  datedDate: dated, maturityDate: maturity, stubType: 'SHORT_FIRST', endOfMonth: true,
  businessDayConvention: 'FOLLOWING', exCouponDays: 0, redemptionPct: '100', yieldConvention: 'TREASURY',
});

export interface Preset { key: string; label: string; note: string; request: PriceRequest }

/**
 * Real instruments use term sheets and auction results published by TreasuryDirect (also in data/validation).
 * Templates are generic structures to edit; their inputs are placeholders, not market data.
 */
export const PRESETS: Preset[] = [
  {
    key: 'ust10-curve',
    label: 'UST 5.000% 15-Nov-2036 (91282CRX1) · off Treasury curve',
    note: 'Real 10-year note; priced off the real Treasury par curve of the latest date on or before settlement.',
    request: { termSheet: treasury('91282CRX1', '0.05', '2026-11-15', '2036-11-15'), settlementDate: '2026-12-04', mode: 'CURVE', curve: { source: 'TREASURY' }, zSpread: '0' },
  },
  {
    key: 'ust10-auction',
    label: 'UST 91282CRX1 at its auction high yield 5.020%',
    note: 'Settles on the issue date at the published high yield; TreasuryDirect published price 99.843952.',
    request: { termSheet: treasury('91282CRX1', '0.05', '2026-11-15', '2036-11-15'), settlementDate: '2026-11-16', mode: 'YIELD', yield: '0.0502' },
  },
  {
    key: 'ust30-curve',
    label: 'UST 5.375% 15-Nov-2056 (912810UY2) · off Treasury curve',
    note: 'Real 30-year bond priced off the real Treasury par curve.',
    request: { termSheet: treasury('912810UY2', '0.05375', '2026-11-15', '2056-11-15'), settlementDate: '2026-12-04', mode: 'CURVE', curve: { source: 'TREASURY' }, zSpread: '0' },
  },
  {
    key: 'tbill',
    label: 'UST 26-week bill 912797XF9 at 4.370% discount rate',
    note: 'Real bill; bank-discount ACT/360. TreasuryDirect published price 97.790722.',
    request: {
      termSheet: { ...treasury('912797XF9', '0', '2026-12-03', '2027-06-03'), bondType: 'ZERO', faceValue: '1000000', dayCount: 'ACT_360', endOfMonth: false, businessDayConvention: 'UNADJUSTED', yieldConvention: 'DISCOUNT' },
      settlementDate: '2026-12-03', mode: 'YIELD', yield: '0.0437',
    },
  },
  {
    key: 'corp-template',
    label: 'Template · corporate 30/360 semi-annual (enter your own price)',
    note: 'Generic structure. Coupon, dates and price are placeholders to edit, not market data.',
    request: {
      termSheet: { ...treasury('CORP-TEMPLATE', '0.0575', '2025-02-15', '2035-02-15'), faceValue: '500000', dayCount: 'THIRTY_360_US', endOfMonth: false, businessDayConvention: 'MODIFIED_FOLLOWING', yieldConvention: 'STREET' },
      settlementDate: '2026-12-04', mode: 'PRICE', cleanPrice: '98.75',
    },
  },
  {
    key: 'zero-template',
    label: 'Template · 20-year zero coupon (STRIPS-style)',
    note: 'Generic structure priced off the real Treasury curve plus a z-spread you choose.',
    request: {
      termSheet: { ...treasury('ZERO-TEMPLATE', '0', '2026-11-15', '2046-11-15'), bondType: 'ZERO', yieldConvention: 'COMPOUNDED' },
      settlementDate: '2026-12-04', mode: 'CURVE', curve: { source: 'TREASURY' }, zSpread: '0.0015',
    },
  },
];

export const DEFAULT_REQUEST: PriceRequest = PRESETS[0].request;

export const OPTIONS = {
  bondType: [{ value: 'FIXED', label: 'Fixed coupon' }, { value: 'ZERO', label: 'Zero coupon' }],
  frequency: [
    { value: 'ANNUAL', label: 'Annual' }, { value: 'SEMI_ANNUAL', label: 'Semi-annual' },
    { value: 'QUARTERLY', label: 'Quarterly' }, { value: 'MONTHLY', label: 'Monthly' },
  ],
  dayCount: [
    { value: 'ACT_ACT_ICMA', label: 'ACT/ACT ICMA' }, { value: 'ACT_ACT_ISDA', label: 'ACT/ACT ISDA' },
    { value: 'ACT_360', label: 'ACT/360' }, { value: 'ACT_365F', label: 'ACT/365 Fixed' },
    { value: 'THIRTY_360_US', label: '30/360 US' }, { value: 'THIRTY_E_360', label: '30E/360' },
  ],
  businessDayConvention: [
    { value: 'FOLLOWING', label: 'Following' }, { value: 'MODIFIED_FOLLOWING', label: 'Modified following' },
    { value: 'PRECEDING', label: 'Preceding' }, { value: 'MODIFIED_PRECEDING', label: 'Modified preceding' },
    { value: 'UNADJUSTED', label: 'Unadjusted' },
  ],
  stubType: [
    { value: 'SHORT_FIRST', label: 'Short first' }, { value: 'LONG_FIRST', label: 'Long first' },
    { value: 'SHORT_LAST', label: 'Short last' }, { value: 'LONG_LAST', label: 'Long last' },
  ],
  yieldConvention: [
    { value: 'STREET', label: 'Street (Excel PRICE/YIELD)' }, { value: 'TREASURY', label: 'US Treasury (Moosmüller)' },
    { value: 'COMPOUNDED', label: 'ICMA compounded' }, { value: 'SIMPLE', label: 'Money-market simple (zero only)' },
    { value: 'DISCOUNT', label: 'Bank discount (zero only)' },
  ],
};
