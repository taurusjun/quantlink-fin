import { Navigate, Route, Routes } from 'react-router-dom'
import { isAuthenticated } from './api/client'
import AppShell from './components/AppShell'
import Audit from './pages/Audit'
import Dashboard from './pages/Dashboard'
import Login from './pages/Login'
import Indicators from './pages/Indicators'
import ManualOrder from './pages/ManualOrder'
import Monitoring from './pages/Monitoring'
import OptionChain from './pages/OptionChain'
import Orders from './pages/Orders'
import Strategies from './pages/Strategies'

function ProtectedShell() {
  return isAuthenticated() ? <AppShell /> : <Navigate to="/login" replace />
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route element={<ProtectedShell />}>
        <Route path="/" element={<Dashboard />} />
        <Route path="/options" element={<OptionChain />} />
        <Route path="/orders" element={<Orders />} />
        <Route path="/manual" element={<ManualOrder />} />
        <Route path="/indicators" element={<Indicators />} />
        <Route path="/strategies" element={<Strategies />} />
        <Route path="/monitor" element={<Monitoring />} />
        <Route path="/audit" element={<Audit />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  )
}
