import { useEffect } from 'react'
import { Link as RouterLink, Outlet, useLocation } from 'react-router-dom'
import { AppBar, Box, Button, Chip, Container, Toolbar, Typography } from '@mui/material'
import { ThemeProvider } from '@mui/material/styles'
import { buildDeskTheme, deskPalette } from '../vol-desk/theme'
import { OptionPanelProvider } from './useOptionPanel'
import { TradeAlertToast } from './TradeAlertToast'
export const PANEL_TITLE = '期权行情面板'

/** Navigation labels of the panel, also used for the document title. */
export function panelCrumb(path: string): string {
  const chainId = path.split('/')[2]
  return chainId ? `${chainId} 报价` : '品种月份'
}

function useDocumentTitle(title: string) {
  useEffect(() => {
    const previous = document.title
    document.title = title
    return () => { document.title = previous }
  }, [title])
}

/**
 * Layout of the option panel. It shares the desk's light chrome but not its
 * state: the panel shows raw quotes and the vols they imply, nothing else.
 */
export default function OptionPanelLayout() {
  const location = useLocation()
  useDocumentTitle(panelCrumb(location.pathname))

  return (
    <ThemeProvider theme={buildDeskTheme()}>
      <OptionPanelProvider>
        <Box data-testid="option-panel-shell"
          sx={{ minHeight: '100vh', bgcolor: deskPalette.canvas, color: deskPalette.text }}>
          <AppBar position="sticky" elevation={0} sx={{ bgcolor: deskPalette.navy, color: '#fff' }}>
            <Toolbar sx={{ gap: 2, minHeight: 56 }}>
              <Typography variant="h6" sx={{ fontSize: 19, letterSpacing: 0.4, fontWeight: 700 }}>
                {PANEL_TITLE}
              </Typography>
              <Chip size="small" variant="outlined"
                sx={{ color: 'rgba(255,255,255,0.85)', borderColor: 'rgba(255,255,255,0.35)' }}
                label="原始报价 · 即时C" />
              <Box sx={{ flex: 1 }} />
              <Button size="small" component={RouterLink} to="/" color="inherit">
                返回交易终端
              </Button>
            </Toolbar>
          </AppBar>
          <Container maxWidth={false} sx={{ maxWidth: 1560, py: { xs: 2, md: 3 } }}>
            <Outlet />
          </Container>
          <TradeAlertToast />
          <Box sx={{ borderTop: `1px solid ${deskPalette.border}`, py: 2, mt: 3 }}>
            <Container maxWidth={false} sx={{ maxWidth: 1560 }}>
              <Typography variant="caption" color="text.secondary">
                散点是原始盘口和由期货中间价反解的 IV，一条不剔除；曲线是当帧的即时C
                （SVI 骨架 + C² 样条残差），流动性不足的帧退回骨架并标注。
                数据由运行侧计算（Redis 首屏 + 逐笔推送），控制面只存储与转发。
              </Typography>
            </Container>
          </Box>
        </Box>
      </OptionPanelProvider>
    </ThemeProvider>
  )
}
