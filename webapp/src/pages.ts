import { ComponentType, lazy } from "react";

// Pages are loaded on first use, so that, for example, the history page does not load echarts.
// When a page of an old build is gone, the import resolves without a module while the page
// reloads (see main.tsx), so the page keeps loading instead of failing.
const page = <T,>(load: () => Promise<T | undefined>, pick: (module: T) => ComponentType) =>
  lazy(() => load().then(module => module ? { default: pick(module) } : new Promise<never>(() => {})));

export const Dashboard = page(() => import('./components/dashboard'), module => module.Dashboard);
export const Cluster = page(() => import('./components/cluster'), module => module.Cluster);
export const History = page(() => import('./components/history'), module => module.History);
export const RoutingRules = page(() => import('./components/routing-rules'), module => module.RoutingRules);
