import type {
  ApiErrorBody, BatchResult, BenchmarkReport, Bid, CurveResponse, CurveSummary, DemandResult, HistoryPoint,
  InvariantReport, ParityReport, PriceRequest, PriceResponse, SystemInfo,
} from './types';

/** Error carrying the backend's structured validation messages. */
export class ApiError extends Error {
  readonly status: number;
  readonly violations: { field: string; message: string }[];
  constructor(status: number, body: Partial<ApiErrorBody>) {
    super(body.message || `Request failed (${status})`);
    this.status = status;
    this.violations = body.violations ?? [];
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response;
  try {
    res = await fetch(path, init);
  } catch {
    throw new ApiError(0, { message: 'Cannot reach the BondX API. Is the backend running on port 8080?' });
  }
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  let body: unknown = undefined;
  try { body = text ? JSON.parse(text) : undefined; } catch { /* non-JSON */ }
  if (!res.ok) throw new ApiError(res.status, (body as ApiErrorBody) ?? { message: text });
  return body as T;
}

const json = (body: unknown): RequestInit => ({
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
});

function upload(file: File | Blob, name = 'file'): RequestInit {
  const fd = new FormData();
  fd.append(name, file);
  return { method: 'POST', body: fd };
}

export const api = {
  price: (req: PriceRequest) => request<PriceResponse>('/api/v1/pricing/price', json(req)),
  curves: () => request<CurveSummary>('/api/v1/market/curves'),
  curve: (date: string) => request<CurveResponse>(`/api/v1/market/curves/${date}`),
  history: (tenors: string[]) => request<HistoryPoint[]>(`/api/v1/market/history?tenors=${encodeURIComponent(tenors.join(','))}`),
  bootstrapCsv: (file: File, quoteType: string) =>
    request<CurveResponse>(`/api/v1/market/bootstrap-csv?quoteType=${quoteType}`, upload(file)),
  demand: (bids: Bid[], issueSize?: string, bond?: PriceRequest) =>
    request<DemandResult>('/api/v1/demand/elasticity', json({ bids, issueSize: issueSize || undefined, bond })),
  sampleBids: () => request<Bid[]>('/api/v1/demand/sample-bids'),
  batchCsv: (file: File | Blob) => request<BatchResult>('/api/v1/batch/price-csv', upload(file)),
  sampleCsv: async () => (await fetch('/api/v1/batch/sample')).text(),
  benchmark: (cfg: { portfolioSize: number; trials: number; warmupPasses: number; threadCounts?: number[] }) =>
    request<BenchmarkReport>('/api/v1/benchmark/run', json(cfg)),
  latestBenchmark: () => request<BenchmarkReport | undefined>('/api/v1/benchmark/latest'),
  recordedBenchmark: () => request<BenchmarkReport | undefined>('/api/v1/benchmark/recorded'),
  parity: () => request<ParityReport>('/api/v1/verification/treasury'),
  invariants: (seed: number, count: number) => request<InvariantReport>('/api/v1/verification/invariants', json({ seed, count })),
  system: () => request<SystemInfo>('/api/v1/system/info'),
};
