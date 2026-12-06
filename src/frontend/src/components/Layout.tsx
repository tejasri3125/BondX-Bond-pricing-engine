import { useEffect, useState, type ReactNode } from 'react';
import { useAppState } from '../state/AppState';
import { cx } from './ui';

export type RouteKey = 'overview' | 'pricing' | 'market' | 'risk' | 'demand' | 'batch' | 'benchmarks' | 'verification';

export const ROUTES: { key: RouteKey; label: string; group: string; icon: ReactNode }[] = [
  { key: 'overview', label: 'Overview', group: 'Analytics', icon: <path d="M3 13h4V3H3v10Zm6 4h4V7H9v10Zm6-6h4V3h-4v8Z" /> },
  { key: 'pricing', label: 'Pricing Calculator', group: 'Analytics', icon: <path d="M5 3h10a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Zm1 3v3h8V6H6Zm0 5v2h2v-2H6Zm4 0v2h2v-2h-2Zm4 0v5h0v-5Zm-8 4v2h2v-2H6Zm4 0v2h2v-2h-2Z" /> },
  { key: 'market', label: 'Market Data & Curves', group: 'Analytics', icon: <path d="M3 17 8 11l4 3 6-9" fill="none" strokeWidth="2" stroke="currentColor" /> },
  { key: 'risk', label: 'Risk Analytics', group: 'Analytics', icon: <path d="M10 2 3 5v5c0 4 3 7 7 8 4-1 7-4 7-8V5l-7-3Z" /> },
  { key: 'demand', label: 'Demand Elasticity', group: 'Analytics', icon: <path d="M3 4c4 0 6 3 7 6s3 6 7 6" fill="none" strokeWidth="2" stroke="currentColor" /> },
  { key: 'batch', label: 'Batch Pricing', group: 'Operations', icon: <path d="M3 4h14v3H3V4Zm0 5h14v3H3V9Zm0 5h14v3H3v-3Z" /> },
  { key: 'benchmarks', label: 'Performance', group: 'Operations', icon: <path d="M10 3a8 8 0 1 0 8 8h-2a6 6 0 1 1-6-6V3Zm0 4v4l4 2" /> },
  { key: 'verification', label: 'Verification', group: 'Operations', icon: <path d="m4 10 4 4 8-8" fill="none" strokeWidth="2.2" stroke="currentColor" /> },
];

export function Layout({ route, onNavigate, children, curveDate }: {
  route: RouteKey; onNavigate: (r: RouteKey) => void; children: ReactNode; curveDate?: string;
}) {
  const { theme, toggleTheme } = useAppState();
  const [open, setOpen] = useState(false);
  const groups = [...new Set(ROUTES.map((r) => r.group))];
  const current = ROUTES.find((r) => r.key === route);

  // The sidebar is a drawer on every screen size, closed by default; Escape closes it.
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') setOpen(false); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);

  const logo = <svg viewBox="0 0 32 32" className="h-7 w-7 shrink-0" aria-hidden><rect width="32" height="32" rx="6" fill="#12305a" /><path d="M8 22 L14 14 L18 18 L24 9" stroke="#10b981" strokeWidth="2.5" fill="none" strokeLinecap="round" strokeLinejoin="round" /></svg>;

  const nav = (
    <nav className="on-dark flex h-full flex-col bg-navy-900 text-slate-300" aria-label="Main navigation">
      <div className="flex h-14 items-center gap-2.5 border-b border-white/10 px-5">
        {logo}
        <div className="flex-1">
          <div className="text-[15px] font-semibold tracking-tight text-white">BondX</div>
          <div className="-mt-0.5 text-[10px] uppercase tracking-[0.14em] text-slate-400">Pricing &amp; Analytics</div>
        </div>
        <button onClick={() => setOpen(false)} className="rounded p-1 text-slate-400 hover:bg-white/10 hover:text-white" aria-label="Close navigation">
          <svg viewBox="0 0 20 20" className="h-4 w-4" fill="currentColor"><path d="M5.3 4 10 8.6 14.7 4 16 5.3 11.4 10l4.6 4.7-1.3 1.3L10 11.4 5.3 16 4 14.7 8.6 10 4 5.3 5.3 4Z" /></svg>
        </button>
      </div>
      <div className="flex-1 overflow-y-auto px-3 py-4">
        {groups.map((g) => (
          <div key={g} className="mb-5">
            <div className="px-2 pb-1.5 text-[10px] font-semibold uppercase tracking-[0.14em] text-slate-500">{g}</div>
            {ROUTES.filter((r) => r.group === g).map((r) => (
              <a key={r.key} href={`#/${r.key}`} onClick={() => { onNavigate(r.key); setOpen(false); }}
                aria-current={route === r.key ? 'page' : undefined}
                className={cx('mb-0.5 flex items-center gap-2.5 rounded-md px-2 py-1.5 text-[13px] transition-colors',
                  route === r.key ? 'bg-white/10 font-medium text-white' : 'hover:bg-white/5 hover:text-white')}>
                <svg viewBox="0 0 20 20" className={cx('h-4 w-4', route === r.key ? 'text-emerald-400' : 'text-slate-500')} fill="currentColor" aria-hidden>{r.icon}</svg>
                {r.label}
              </a>
            ))}
          </div>
        ))}
      </div>
      <div className="border-t border-white/10 px-5 py-3 text-[11px] leading-relaxed text-slate-500">
        Decimal128 arithmetic · deterministic<br />Market data: U.S. Treasury
      </div>
    </nav>
  );

  return (
    <div className="flex h-full">
      {open && (
        <div className="fixed inset-0 z-40" role="dialog" aria-modal="true">
          <div className="absolute inset-0 bg-slate-950/50" onClick={() => setOpen(false)} />
          <aside className="absolute inset-y-0 left-0 w-64">{nav}</aside>
        </div>
      )}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex h-14 shrink-0 items-center justify-between gap-3 border-b border-slate-200 bg-white px-4 dark:border-slate-800 dark:bg-slate-900 lg:px-6">
          <div className="flex items-center gap-3">
            <button className="rounded p-1.5 text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800" onClick={() => setOpen(true)} aria-label="Open navigation" aria-expanded={open}>
              <svg viewBox="0 0 20 20" className="h-5 w-5" fill="currentColor"><path d="M3 5h14v2H3V5Zm0 4h14v2H3V9Zm0 4h14v2H3v-2Z" /></svg>
            </button>
            <a href="#/overview" onClick={() => onNavigate('overview')} className="flex items-center gap-2" aria-label="BondX home">
              {logo}<span className="hidden text-[15px] font-semibold tracking-tight text-slate-900 sm:inline dark:text-white">BondX</span>
            </a>
            <div className="text-[13px] text-slate-500 dark:text-slate-400">
              <span className="hidden sm:inline">/ </span><span className="font-medium text-slate-800 dark:text-slate-100">{current?.label}</span>
            </div>
          </div>
          <div className="flex items-center gap-3">
            {curveDate && (
              <span className="hidden items-center gap-1.5 rounded-md border border-slate-200 px-2 py-1 text-[11px] text-slate-600 sm:inline-flex dark:border-slate-700 dark:text-slate-300">
                <span className="h-1.5 w-1.5 rounded-full bg-emerald-500" aria-hidden />UST par curve as of <span className="num font-medium">{curveDate}</span>
              </span>
            )}
            <button onClick={toggleTheme} className="rounded-md border border-slate-200 p-1.5 text-slate-600 hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
              aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'} title={theme === 'dark' ? 'Light mode' : 'Dark mode'}>
              {theme === 'dark'
                ? <svg viewBox="0 0 20 20" className="h-4 w-4" fill="currentColor"><path d="M10 4a1 1 0 0 1-1-1V2a1 1 0 1 1 2 0v1a1 1 0 0 1-1 1Zm0 12a6 6 0 1 0 0-12 6 6 0 0 0 0 12Z" transform="scale(.85) translate(1.8 2.5)" /></svg>
                : <svg viewBox="0 0 20 20" className="h-4 w-4" fill="currentColor"><path d="M15.5 12.5A6.5 6.5 0 0 1 7.5 4.5a6.5 6.5 0 1 0 8 8Z" /></svg>}
            </button>
          </div>
        </header>
        <main className="min-w-0 flex-1 overflow-y-auto px-4 py-5 lg:px-6">{children}</main>
      </div>
    </div>
  );
}
