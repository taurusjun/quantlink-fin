import { Navigate, Route, Routes } from 'react-router-dom'
import { isAuthenticated } from './api/client'
import AppShell from './components/AppShell'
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
import ManualOrder from './pages/ManualOrder'
import MetaConfig from './pages/MetaConfig'
import Monitoring from './pages/Monitoring'
import OptionChain from './pages/OptionChain'
import { MarketDataProvider } from './hooks/useMarketData'
import Orders from './pages/Orders'
import Strategies from './pages/Strategies'
import StrategyCenter from './pages/StrategyCenter'
import SystemAlerts from './pages/SystemAlerts'
import Runbook from './pages/Runbook'
import StrategyView from './pages/StrategyView'
import Venues from './pages/Venues'

function ProtectedShell() {
  return isAuthenticated() ? <AppShell /> : <Navigate to="/login" replace />
}

export default function App() {
  return (
    <MarketDataProvider>
      <Routes>
      <Route path="/login" element={<Login />} />
      <Route element={<ProtectedShell />}>
        <Route path="/" element={<Dashboard />} />
        <Route path="/options" element={<OptionChain />} />
        <Route path="/orders" element={<Orders />} />
        <Route path="/accounting" element={<Accounting />} />
        <Route path="/manual" element={<ManualOrder />} />
        <Route path="/indicators" element={<Indicators />} />
        <Route path="/strategy-center" element={<StrategyCenter />} />
        <Route path="/strategies" element={<Strategies />} />
        <Route path="/common-config" element={<CommonConfig />} />
        <Route path="/strategy-view" element={<StrategyView />} />
        <Route path="/meta" element={<MetaConfig />} />
        <Route path="/fees" element={<Fees />} />
        <Route path="/venues" element={<Venues />} />
        <Route path="/execution" element={<Execution />} />
        <Route path="/monitor" element={<Monitoring />} />
        <Route path="/system-alerts" element={<SystemAlerts />} />
        <Route path="/runbooks/system-alerts" element={<Runbook />} />
        <Route path="/alerts" element={<Alerts />} />
        <Route path="/approvals" element={<Approvals />} />
        <Route path="/calendar" element={<Calendar />} />
        <Route path="/audit" element={<Audit />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
      </Routes>
    </MarketDataProvider>
  )
}
