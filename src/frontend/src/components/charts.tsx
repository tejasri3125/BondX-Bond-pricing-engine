import type { ReactNode } from 'react';
import { useAppState } from '../state/AppState';

/**
 * Chart palette. Categorical slots are assigned in fixed order (never cycled) and were validated with the dataviz
 * palette checker: light against #ffffff, dark against slate-900 #0f172a (lightness band, chroma, adjacent CVD
 * separation, normal-vision floor). Grid, axis and tick inks were darkened (light) / lightened (dark) for
 * higher contrast; the series colours are unchanged. Light slots 3 and 5 are below 3:1 contrast, so every chart ships a legend
 * and a table view of the same numbers.
 */
const LIGHT = {
  series: ['#1f5fbf', '#0f9f78', '#f47230', '#6a4ce2', '#ee7fac'],
  grid: '#d3dbe5', axis: '#94a3b8', tick: '#475569', text: '#0f172a', surface: '#ffffff', muted: '#64748b',
};
const DARK = {
  series: ['#4f8fe8', '#14b88c', '#e76624', '#9887ef', '#e24d8b'],
  grid: '#2b3a50', axis: '#526177', tick: '#c3cddb', text: '#f1f5f9', surface: '#0f172a', muted: '#8b98ab',
};

export function useChartTheme() {
  const { theme } = useAppState();
  return theme === 'dark' ? DARK : LIGHT;
}

export const axisProps = (t: ReturnType<typeof useChartTheme>) => ({
  stroke: t.axis,
  tick: { fill: t.tick, fontSize: 11 },
  tickLine: false,
});

/** Tooltip shell matching the app's cards (text in text inks; a colored key carries identity). */
export function ChartTooltip({ title, rows }: { title: ReactNode; rows: { color?: string; label: string; value: ReactNode }[] }) {
  return (
    <div className="rounded-md border border-slate-200 bg-white px-3 py-2 text-xs shadow-lg dark:border-slate-700 dark:bg-slate-900">
      <div className="mb-1 font-semibold text-slate-800 dark:text-slate-100">{title}</div>
      {rows.map((r, i) => (
        <div key={i} className="flex items-center justify-between gap-4">
          <span className="flex items-center gap-1.5 text-slate-500 dark:text-slate-400">
            {r.color && <span className="inline-block h-0.5 w-3 rounded" style={{ background: r.color }} />}
            {r.label}
          </span>
          <span className="num font-medium text-slate-900 dark:text-slate-100">{r.value}</span>
        </div>
      ))}
    </div>
  );
}

export function Legend({ items }: { items: { color: string; label: string; dashed?: boolean }[] }) {
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-600 dark:text-slate-300">
      {items.map((i) => (
        <span key={i.label} className="inline-flex items-center gap-1.5">
          <svg width="16" height="6" aria-hidden><line x1="0" y1="3" x2="16" y2="3" stroke={i.color} strokeWidth="2" strokeDasharray={i.dashed ? '4 3' : undefined} /></svg>
          {i.label}
        </span>
      ))}
    </div>
  );
}

/** Dot renderer that marks only rows flagged `node` (e.g. published input quotes), keeping interpolated rows plain. */
export function nodeDot(color: string, surface: string) {
  return function NodeDot(props: { cx?: number; cy?: number; index?: number; payload?: { node?: boolean } }) {
    const { cx, cy, index, payload } = props;
    if (!payload?.node || cx === undefined || cy === undefined) return <g key={`d${index}`} />;
    return <circle key={`d${index}`} cx={cx} cy={cy} r={3.5} fill={color} stroke={surface} strokeWidth={2} />;
  };
}
