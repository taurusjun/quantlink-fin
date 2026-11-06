import { useState } from 'react'
import { useOnline } from '../hooks/useOnline'
import { NavLink, Outlet, useLocation } from 'react-router-dom'
import {
  AppBar,
  Box,
  Chip,
  Divider,
  Drawer,
  List,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  Toolbar,
  Typography,
} from '@mui/material'
import DashboardIcon from '@mui/icons-material/Dashboard'
import CandlestickChartIcon from '@mui/icons-material/CandlestickChart'
import ReceiptLongIcon from '@mui/icons-material/ReceiptLong'
import SwapHorizIcon from '@mui/icons-material/SwapHoriz'
import TuneIcon from '@mui/icons-material/Tune'
import MonitorHeartIcon from '@mui/icons-material/MonitorHeart'
import HistoryIcon from '@mui/icons-material/History'
import InsightsIcon from '@mui/icons-material/Insights'

const DRAWER_WIDTH = 220

const NAV = [
  { to: '/', label: '交易驾驶舱', icon: <DashboardIcon fontSize="small" /> },
  { to: '/options', label: '期权链', icon: <CandlestickChartIcon fontSize="small" /> },
  { to: '/orders', label: '订单/成交', icon: <ReceiptLongIcon fontSize="small" /> },
  { to: '/manual', label: '手工交易', icon: <SwapHorizIcon fontSize="small" /> },
  { to: '/indicators', label: '指标中心', icon: <InsightsIcon fontSize="small" /> },
  { to: '/strategies', label: '策略配置', icon: <TuneIcon fontSize="small" /> },
  { to: '/monitor', label: '系统监控', icon: <MonitorHeartIcon fontSize="small" /> },
  { to: '/audit', label: '审计日志', icon: <HistoryIcon fontSize="small" /> },
]

export default function AppShell() {
  const online = useOnline()
  const [connected] = useState(true)
  const location = useLocation()

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }} data-testid="app-shell">
      <AppBar
        position="fixed"
        color="inherit"
        elevation={0}
        sx={{ zIndex: (theme) => theme.zIndex.drawer + 1, borderBottom: 1, borderColor: 'divider' }}
      >
        <Toolbar variant="dense" sx={{ gap: 2 }}>
          <Typography variant="h6" sx={{ letterSpacing: 0.5 }}>
            quantlink-fin
          </Typography>
          <Typography variant="caption" color="text.secondary">
            期权/期货交易平台
          </Typography>
          <Box sx={{ flex: 1 }} />
          <Chip
            size="small"
            color={!online ? 'warning' : connected ? 'success' : 'error'}
            label={!online ? '离线只读' : connected ? '交易通道已连接' : '交易通道断开'}
          />
          <Typography variant="caption" color="text.secondary">
            CTP-盛立 / SIM
          </Typography>
          <Typography variant="caption" color="text.secondary">
            {location.pathname}
          </Typography>
        </Toolbar>
      </AppBar>

      <Drawer
        variant="permanent"
        sx={{
          width: DRAWER_WIDTH,
          flexShrink: 0,
          '& .MuiDrawer-paper': {
            width: DRAWER_WIDTH,
            boxSizing: 'border-box',
            borderRight: 1,
            borderColor: 'divider',
          },
        }}
      >
        <Toolbar variant="dense" />
        <List dense sx={{ px: 1 }}>
          {NAV.map((item) => (
            <ListItemButton
              key={item.to}
              component={NavLink}
              to={item.to}
              end={item.to === '/'}
              sx={{
                borderRadius: 1,
                mb: 0.5,
                '&.active': { bgcolor: 'action.selected' },
              }}
            >
              <ListItemIcon sx={{ minWidth: 32 }}>{item.icon}</ListItemIcon>
              <ListItemText primary={item.label} primaryTypographyProps={{ fontSize: 13 }} />
            </ListItemButton>
          ))}
        </List>
        <Divider sx={{ my: 1 }} />
        <Box sx={{ px: 2, py: 1 }}>
          <Typography variant="caption" color="text.secondary">
            账户
          </Typography>
          <Typography variant="body2">TEST-001 · 模拟</Typography>
          <Typography variant="caption" color="text.secondary">
            版本 0.1.0 · M0
          </Typography>
        </Box>
      </Drawer>

      <Box component="main" sx={{ flex: 1, minWidth: 0, p: 2, mt: 6 }}>
        <Outlet />
      </Box>
    </Box>
  )
}
