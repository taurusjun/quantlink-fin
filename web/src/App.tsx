import { Navigate, Route, Routes } from 'react-router-dom'
import { isAuthenticated } from './api/client'
import AppShell from './components/AppShell'
import { ConfirmProvider } from './components/ConfirmDialog'
import Alerts from './pages/Alerts'
import Approvals from './pages/Approvals'
import Audit from './pages/Audit'
import Calendar from './pages/Calendar'
import CommonConfig from './pages/CommonConfig'
import Dashboard from './pages/Dashboard'
import Accounting from './pages/Accounting'
import Execution from './pages/Execution'
import Fees from './pages/Fees'
import Login from './pages/Login'
import Indicators from './pages/Indicators'
import MetaConfig from './pages/MetaConfig'
import { MarketDataProvider } from './hooks/useMarketData'
import StrategyCenter from './pages/StrategyCenter'
import StrategyWizard from './pages/StrategyWizard'
import MonitoringV2 from './pages/MonitoringV2'
import ManualBook from './pages/ManualBook'
import OrdersV2 from './pages/OrdersV2'
import RiskThresholds from './pages/RiskThresholds'
import OptionChainV2 from './pages/OptionChainV2'
import SystemAlerts from './pages/SystemAlerts'
import Runbook from './pages/Runbook'
import Scheduler from './pages/Scheduler'
import SnapshotHistory from './pages/SnapshotHistory'
import Venues from './pages/Venues'
import VolDeskLayout from './vol-desk/VolDeskLayout'
import VolDeskOverview from './vol-desk/VolDeskOverview'
import VolDeskExpiry from './vol-desk/VolDeskExpiry'
import { CarryStateProvider } from './vol-desk/useCarryState'
import OptionPanelLayout from './option-panel/OptionPanelLayout'
import OptionPanelOverview from './option-panel/OptionPanelOverview'
import OptionPanelChain from './option-panel/OptionPanelChain'

function ProtectedShell() {
  return isAuthenticated() ? <AppShell /> : <Navigate to="/login" replace />
}

/** The desk has its own chrome, but uses the same authentication and socket. */
function ProtectedDesk() {
  return isAuthenticated() ? (
    <CarryStateProvider>
      <VolDeskLayout />
    </CarryStateProvider>
  ) : <Navigate to="/login" replace />
}

/** The option panel has its own chrome and state; the socket is the global one. */
function ProtectedOptionPanel() {
  return isAuthenticated() ? <OptionPanelLayout /> : <Navigate to="/login" replace />
}

export default function App() {
  return (
    <ConfirmProvider>
      <MarketDataProvider>
        <Routes>
      <Route path="/login" element={<Login />} />
      <Route path="/vol-desk" element={<ProtectedDesk />}>
        <Route index element={<VolDeskOverview />} />
        <Route path=":strategyId/:expiry" element={<VolDeskExpiry />} />
      </Route>
      <Route path="/option-panel" element={<ProtectedOptionPanel />}>
        <Route index element={<OptionPanelOverview />} />
        <Route path=":chainId" element={<OptionPanelChain />} />
      </Route>
      <Route element={<ProtectedShell />}>
        <Route path="/" element={<Dashboard />} />
        <Route path="/accounting" element={<Accounting />} />
        <Route path="/indicators" element={<Indicators />} />
        <Route path="/strategy-center" element={<StrategyCenter />} />
        <Route path="/strategy-center/new" element={<StrategyWizard />} />
        <Route path="/options" element={<OptionChainV2 />} />
        <Route path="/orders" element={<OrdersV2 />} />
        <Route path="/manual-book" element={<ManualBook />} />
        <Route path="/monitor" element={<MonitoringV2 />} />
        <Route path="/common-config" element={<CommonConfig />} />
        <Route path="/meta" element={<MetaConfig />} />
        <Route path="/fees" element={<Fees />} />
        <Route path="/venues" element={<Venues />} />
        <Route path="/execution" element={<Execution />} />
        <Route path="/system-alerts" element={<SystemAlerts />} />
        <Route path="/risk-thresholds" element={<RiskThresholds />} />
        <Route path="/runbooks/system-alerts" element={<Runbook />} />
        <Route path="/alerts" element={<Alerts />} />
        <Route path="/approvals" element={<Approvals />} />
        <Route path="/calendar" element={<Calendar />} />
        <Route path="/scheduler" element={<Scheduler />} />
        <Route path="/snapshots" element={<SnapshotHistory />} />
        <Route path="/audit" element={<Audit />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
        </Routes>
      </MarketDataProvider>
    </ConfirmProvider>
  )
}
