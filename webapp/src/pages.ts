import { lazy } from "react";

// Pages are loaded on first use, so that, for example, the history page does not load echarts
export const Dashboard = lazy(() => import('./components/dashboard').then(module => ({ default: module.Dashboard })));
export const Cluster = lazy(() => import('./components/cluster').then(module => ({ default: module.Cluster })));
export const History = lazy(() => import('./components/history').then(module => ({ default: module.History })));
export const RoutingRules = lazy(() => import('./components/routing-rules').then(module => ({ default: module.RoutingRules })));
