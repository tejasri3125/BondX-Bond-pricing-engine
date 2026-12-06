// API types. Decimal values arrive as strings (exact BigDecimal); convert only for display/charts.
export type Dec = string;
export type Mode = 'YIELD' | 'PRICE' | 'CURVE';

export interface TermSheet {
  id?: string;
  bondType: 'FIXED' | 'ZERO';
  faceValue: string;
  couponRate: string;
  frequency: 'ANNUAL' | 'SEMI_ANNUAL' | 'QUARTERLY' | 'MONTHLY';
  dayCount: string;
  datedDate: string;
  maturityDate: string;
  firstCouponDate?: string;
  penultimateCouponDate?: string;
  stubType: string;
  endOfMonth: boolean;
  businessDayConvention: string;
  holidays?: string[];
  exCouponDays: number;
  redemptionPct: string;
  yieldConvention: string;
}

export interface PriceRequest {
  termSheet: TermSheet;
  settlementDate: string;
  mode: Mode;
  yield?: string;
  cleanPrice?: string;
  curve?: { source: 'TREASURY' | 'CUSTOM'; date?: string };
  zSpread?: string;
  scenarioShiftsBp?: number[];
}

export interface CashFlowRow {
  index: number; type: 'COUPON' | 'PRINCIPAL'; accrualStart: string; accrualEnd: string; paymentDate: string;
  amountPer100: Dec; amount: Dec; periods: Dec; years: Dec; discountFactor: Dec; presentValue: Dec;
}

export interface Scenario {
  shiftBp: number; yield: Dec; fullRepriceDirty: Dec; durationApprox: Dec; durationConvexityApprox: Dec; pctChange: Dec;
}

export interface PriceResponse {
  id?: string;
  mode: Mode;
  settlementDate: string;
  pricing: {
    cleanPrice: Dec; dirtyPrice: Dec; accruedInterest: Dec; accruedDays: number; yield: Dec; zSpread?: Dec;
    exCoupon: boolean; faceValue: Dec; settlementAmount: Dec; principalAmount: Dec; accruedAmount: Dec;
  };
  risk: {
    macaulayDuration: Dec; modifiedDuration: Dec; convexity: Dec; effectiveDuration?: Dec; effectiveConvexity?: Dec;
    dv01Per100: Dec; dv01Position: Dec; yieldElasticity: Dec;
  };
  scenarios?: Scenario[];
  keyRates?: { curveDate: string; rates: { tenorYears: Dec; duration: Dec; dv01Per100: Dec }[]; parallelDuration: Dec; sumOfKeyRates: Dec };
  cashFlows?: CashFlowRow[];
  schedule: {
    totalPeriods: number; regularPeriods: number; firstPeriodRegular: boolean; lastPeriodRegular: boolean;
    currentPeriodIndex: number; previousCouponDate: string; nextCouponDate: string; remainingFlows: number;
  };
  diagnostics: { solverMethod: string; solverIterations: number; computeMicros: number; curveDate?: string; roundingPolicy: string };
}

export interface CurveSummary {
  source: string; firstDate: string; latestDate: string; dates: number; tenors: string[]; availableDates: string[]; rejectedRows: number;
}

export interface CurveRow {
  tenorYears: Dec; parYield?: Dec; discountFactor: Dec; zeroRateContinuous: Dec; zeroRateSemiAnnual: Dec; forwardRate: Dec; inputNode: boolean;
}

export interface CurveResponse {
  date?: string; source: string; quoteType: string; quotes: { label: string; tenorYears: Dec; rate: Dec }[]; curve: CurveRow[];
}

export interface HistoryPoint { date: string; rates: Record<string, Dec>; spread2s10s?: Dec; spread3m10y?: Dec }

export interface BatchRow {
  row: number; id: string; status: 'OK' | 'ERROR'; mode?: Mode; settlementDate?: string; cleanPrice?: Dec; dirtyPrice?: Dec;
  accruedInterest?: Dec; yield?: Dec; zSpread?: Dec; macaulayDuration?: Dec; modifiedDuration?: Dec; convexity?: Dec;
  dv01Per100?: Dec; settlementAmount?: Dec; error?: string;
}

export interface BatchResult {
  summary: { rows: number; succeeded: number; failed: number; elapsedMicros: number; throughputPerSecond: number; threads: number };
  rows: BatchRow[];
}

export interface Bid { price: string; quantity: string }

export interface DemandResult {
  curve: { price: Dec; bidQuantity: Dec; cumulativeQuantity: Dec; revenue: Dec; arcElasticityToNext?: Dec }[];
  regression?: {
    elasticity: number; intercept: number; standardError: number; tStatistic: number; pValue: number;
    ci95Low: number; ci95High: number; rSquared: number; observations: number; classification: string;
  };
  clearing?: { issueSize: Dec; totalDemand: Dec; bidToCover: Dec; clearingPrice: Dec; marginalFillRatio: Dec; fullySubscribed: boolean; proceeds: Dec };
  yieldLink?: { modifiedDuration: Dec; yield?: Dec; demandChangePctPerBp: Dec; yieldElasticityOfDemand?: Dec };
  revenueMaximizingPoint: { price: Dec; cumulativeQuantity: Dec; revenue: Dec };
}

export interface BenchmarkReport {
  config: { portfolioSize: number; trials: number; warmupPasses: number; threadCounts: number[] };
  environment: { javaVersion: string; jvm: string; os: string; arch: string; availableProcessors: number; maxHeapMb: number; timestampUtc: string; seed: number };
  latency: { workload: string; samples: number; p50Micros: number; p90Micros: number; p99Micros: number; p999Micros: number; maxMicros: number; meanMicros: number }[];
  scaling: { threads: number; trials: number; meanOpsPerSec: number; stdDevOpsPerSec: number; ci95Low: number; ci95High: number; speedup: number; efficiency: number; trialOpsPerSec: number[]; resultHash: string }[];
  deterministicAcrossThreadCounts: boolean;
  ablation: { bonds: number; flowsTotal: number; naiveMicrosPerBond: number; optimizedMicrosPerBond: number; speedup: number; resultsAgree: boolean; maxAbsDifference: string };
  batchErrors: number;
  totalMillis: number;
  methodology: string;
}

export interface ParityCase {
  cusip: string; type: string; term: string; issueDate: string; maturityDate: string; inputRatePct: Dec;
  publishedPrice: Dec; computedPrice?: Dec; publishedAccruedPer1000?: Dec; computedAccruedPer1000?: Dec;
  priceMatch: boolean; accruedMatch: boolean; error?: string;
}

export interface ParityReport {
  couponCases: number; couponPriceMatches: number; couponAccruedMatches: number; billCases: number; billPriceMatches: number;
  maxAbsPriceDiff: Dec; mismatches: ParityCase[]; sample: ParityCase[];
}

export interface InvariantReport {
  seed: number; bonds: number; counts: Record<string, [number, number]>; failures: { invariant: string; bondId: string; detail: string }[];
  elapsedMillis: number; passed: boolean; totalChecks: number;
}

export interface SystemInfo {
  version: string; javaVersion: string; processors: number; maxHeapMb: number; pricingThreads: number;
  startupEvaluation?: {
    latestCurveDate: string; passed: boolean; elapsedMillis: number;
    portfolio: BatchResult; parity: ParityReport; invariants: InvariantReport;
  };
}

export interface ApiErrorBody { status: number; error: string; message: string; violations?: { field: string; message: string }[] }
