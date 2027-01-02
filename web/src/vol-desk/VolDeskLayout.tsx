import { useEffect } from 'react'
import { Link as RouterLink, Outlet, useLocation } from 'react-router-dom'
import {
  Alert, AppBar, Box, Button, Chip, Container, Link, Stack, Toolbar, Typography,
} from '@mui/material'
import { ThemeProvider } from '@mui/material/styles'
import { buildDeskTheme, deskPalette } from './theme'
import { useSecondClock, useStrategyLive } from './useCarryState'
import DeployEnvBadge, { deployEnvCopy, useDeployEnv } from '../components/DeployEnvBadge'

export const DESK_TITLE = 'CARRY / 波动率交易台'

/** Navigation labels of the desk, also used for the document title. */
export function deskCrumb(path: string): string {
  if (path.startsWith('/vol-desk/')) return '品种 / 到期月'
  return '总览'
}

/**
 * Layout of the volatility desk. It is deliberately separate from the dark
 * trading shell: the draft uses a navy header and a light canvas, and the
 * desk only talks to `/api/v1/vol-desk` plus the global `/ws/market` socket.
 */
export default function VolDeskLayout() {
  const location = useLocation()
  const deployEnv = useDeployEnv()
  const envCopy = deployEnvCopy(deployEnv)
  const now = useSecondClock()
  const live = useStrategyLive(location.pathname.split('/')[2])
  useDocumentTitle(`${envCopy.titlePrefix} ${deskCrumb(location.pathname)}`)

  return (
    <ThemeProvider theme={buildDeskTheme()}>
      <Box data-testid="vol-desk-shell"
        sx={{ minHeight: '100vh', bgcolor: deskPalette.canvas, color: deskPalette.text }}>
        <AppBar position="sticky" elevation={0}
          sx={{ bgcolor: deskPalette.navy, color: '#fff' }}>
          <Toolbar sx={{ gap: 2, minHeight: 56 }}>
            <Typography variant="h6" sx={{ fontSize: 19, letterSpacing: 0.4, fontWeight: 700 }}>
              {DESK_TITLE}
            </Typography>
            <Box sx={{ flex: 1 }} />
          <DeployEnvBadge env={deployEnv} compact testId="vol-desk-deploy-env" />
            {deployEnv !== 'prod' && (
              <Chip size="small" variant="outlined"
                sx={{ color: 'rgba(255,255,255,0.85)', borderColor: 'rgba(255,255,255,0.35)' }}
                label="界面草图 · 模拟数据 · 不可交易" />
            )}
            <Button size="small" component={RouterLink} to="/" color="inherit">
              返回交易终端
            </Button>
          </Toolbar>
        </AppBar>
        <Container maxWidth={false} sx={{ maxWidth: 1560, py: { xs: 2, md: 3 } }}>
          {live && now - live.receivedAt > 5_000 && (
            <Alert severity="warning" sx={{ mb: 2 }} data-testid="carry-stale-banner">
              运行体快照已 {Math.round((now - live.receivedAt) / 1000)} 秒未更新：页面显示的是最后一次数据，
              发布与下单已禁用。
            </Alert>
          )}
          <Outlet />
        </Container>
        <Box sx={{ borderTop: `1px solid ${deskPalette.border}`, py: 2, mt: 3 }}>
          <Container maxWidth={false} sx={{ maxWidth: 1560 }}>
            <Stack direction="row" spacing={2} alignItems="center" flexWrap="wrap" useFlexGap>
              <Typography variant="caption" color="text.secondary">
                CARRY 波动率交易台 · 曲线、报价、机会与限价均由策略运行体计算
              </Typography>
              <Link component={RouterLink} to="/" variant="caption" color="text.secondary">
                交易终端
              </Link>
              <Link component={RouterLink} to="/vol-desk" variant="caption" color="text.secondary">
                策略总览
              </Link>
            </Stack>
          </Container>
        </Box>
      </Box>
    </ThemeProvider>
  )
}

function useDocumentTitle(label: string) {
  useEffect(() => {
    document.title = `${label} · ${DESK_TITLE}`
  }, [label])
}
