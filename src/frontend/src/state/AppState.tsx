import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import type { PriceRequest, PriceResponse } from '../lib/types';
import { DEFAULT_REQUEST } from '../lib/presets';

type Theme = 'light' | 'dark';

interface AppStateValue {
  theme: Theme;
  toggleTheme: () => void;
  /** The bond currently being analysed: shared by Pricing, Risk Analytics and Demand pages. */
  request: PriceRequest;
  setRequest: (r: PriceRequest) => void;
  result: PriceResponse | null;
  setResult: (r: PriceResponse | null) => void;
}

const Ctx = createContext<AppStateValue | null>(null);

export function AppStateProvider({ children }: { children: ReactNode }) {
  const [theme, setTheme] = useState<Theme>(() =>
    document.documentElement.classList.contains('dark') ? 'dark' : 'light');
  const [request, setRequest] = useState<PriceRequest>(DEFAULT_REQUEST);
  const [result, setResult] = useState<PriceResponse | null>(null);

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark');
  }, [theme]);

  // Only an explicit toggle is persisted; until then the OS preference applies on each visit.
  const toggleTheme = useCallback(() => setTheme((t) => {
    const next = t === 'dark' ? 'light' : 'dark';
    try { localStorage.setItem('bondx-theme', next); } catch { /* storage unavailable */ }
    return next;
  }), []);
  const value = useMemo(() => ({ theme, toggleTheme, request, setRequest, result, setResult }),
    [theme, toggleTheme, request, result]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAppState(): AppStateValue {
  const v = useContext(Ctx);
  if (!v) throw new Error('useAppState outside provider');
  return v;
}
