import { useEffect, useState } from 'react';
import { Layout, ROUTES, type RouteKey } from './components/Layout';
import { api } from './lib/api';
import { OverviewPage } from './pages/Overview';
import { PricingPage } from './pages/Pricing';
import { MarketPage } from './pages/Market';
import { RiskPage } from './pages/Risk';
import { DemandPage } from './pages/Demand';
import { BatchPage } from './pages/Batch';
import { BenchmarkPage } from './pages/Benchmarks';
import { VerificationPage } from './pages/Verification';

function routeFromHash(): RouteKey {
  const k = window.location.hash.replace(/^#\/?/, '') as RouteKey;
  return ROUTES.some((r) => r.key === k) ? k : 'overview';
}

export default function App() {
  const [route, setRoute] = useState<RouteKey>(routeFromHash);
  const [curveDate, setCurveDate] = useState<string>();

  useEffect(() => {
    const onHash = () => setRoute(routeFromHash());
    window.addEventListener('hashchange', onHash);
    api.curves().then((c) => setCurveDate(c.latestDate)).catch(() => undefined);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);

  const navigate = (r: RouteKey) => { window.location.hash = `/${r}`; setRoute(r); };

  return (
    <Layout route={route} onNavigate={setRoute} curveDate={curveDate}>
      {route === 'overview' && <OverviewPage onNavigate={navigate} />}
      {route === 'pricing' && <PricingPage onNavigate={navigate} />}
      {route === 'market' && <MarketPage />}
      {route === 'risk' && <RiskPage onNavigate={navigate} />}
      {route === 'demand' && <DemandPage onNavigate={navigate} />}
      {route === 'batch' && <BatchPage />}
      {route === 'benchmarks' && <BenchmarkPage />}
      {route === 'verification' && <VerificationPage />}
    </Layout>
  );
}
