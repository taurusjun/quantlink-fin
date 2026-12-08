import { useCallback, useEffect, useState } from 'react'
import { Link as RouterLink } from 'react-router-dom'
import {
  Alert, Box, Card, CardContent, Chip, CircularProgress, Stack, Table, TableBody, TableCell,
  TableHead, TableRow, Typography,
} from '@mui/material'
import { fetchChains } from './api'
import { deskPalette } from '../vol-desk/theme'
import { useSecondClock } from './useOptionPanel'
import { PANEL_LIVE_TTL_MS, type OptionPanelChainSummary } from './types'

const REFRESH_MS = 10_000

function seconds(ms: number) {
  return `${Math.max(0, ms / 1000).toFixed(1)}s`
}

function day(value: number | null) {
  if (value == null) return '—'
  const text = String(value)
  return `${text.slice(0, 4)}-${text.slice(4, 6)}-${text.slice(6)}`
}

/** Which chains the runner has published; the entry point of the panel. */
export default function OptionPanelOverview() {
  const now = useSecondClock()
  const [chains, setChains] = useState<OptionPanelChainSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  const load = useCallback(() => {
    fetchChains()
      .then((rows) => { setChains(rows); setError('') })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '面板列表加载失败'))
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    load()
    // The list itself is a safety net: the chains' contents arrive over the
    // socket, but a chain appearing or disappearing is a storage query.
    const timer = window.setInterval(load, REFRESH_MS)
    return () => window.clearInterval(timer)
  }, [load])

  return (
    <Box data-testid="option-panel-overview">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="caption" color="text.secondary">期权行情 / 品种月份</Typography>
          <Typography variant="h4" sx={{ mt: 0.5 }}>实时报价面板</Typography>
        </Box>
        <Chip size="small" label={`${chains.length} 个链`}
          sx={{ bgcolor: deskPalette.primarySoft, color: deskPalette.primaryDark, fontWeight: 700 }} />
      </Stack>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}

      <Card variant="outlined" sx={{ borderColor: deskPalette.border }}>
        <CardContent sx={{ p: 0 }}>
          {loading ? (
            <Box sx={{ p: 4, textAlign: 'center' }}><CircularProgress size={24} /></Box>
          ) : chains.length === 0 ? (
            <Box sx={{ p: 4 }}>
              <Typography color="text.secondary">
                还没有任何快照。面板进程发布第一条快照后，这里会列出品种月份。
              </Typography>
            </Box>
          ) : (
            <Table size="small">
              <TableHead>
                <TableRow sx={{ bgcolor: '#f8fafc' }}>
                  <TableCell>品种月份</TableCell>
                  <TableCell>到期日</TableCell>
                  <TableCell align="right">交易日</TableCell>
                  <TableCell align="right">合约数</TableCell>
                  <TableCell align="right">版本</TableCell>
                  <TableCell align="right">快照龄</TableCell>
                  <TableCell align="right">状态</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {chains.map((row) => {
                  // the stored snapshot age is measured when it was loaded; a live
                  // event brings it to zero, so the clock only moves between loads
                  const age = Math.max(0, now - Date.parse(row.received_at)) + row.ageMs
                  const stale = age > PANEL_LIVE_TTL_MS
                  return (
                    <TableRow key={row.chain_id} hover>
                      <TableCell>
                        <RouterLink to={`/option-panel/${row.chain_id}`}
                          style={{ color: deskPalette.primary, fontWeight: 600, textDecoration: 'none' }}>
                          {row.chain_id}
                        </RouterLink>
                      </TableCell>
                      <TableCell>{row.expiry_date ?? '—'}</TableCell>
                      <TableCell align="right">{day(row.trading_day)}</TableCell>
                      <TableCell align="right">{row.contract_count}</TableCell>
                      <TableCell align="right">{row.version}</TableCell>
                      <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
                        {seconds(age)}
                      </TableCell>
                      <TableCell align="right">
                        <Chip size="small" label={stale ? '未更新' : '实时'}
                          sx={{
                            bgcolor: stale ? deskPalette.warnSoft : deskPalette.buySoft,
                            color: stale ? deskPalette.warn : deskPalette.buy,
                            fontWeight: 600,
                          }} />
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>
    </Box>
  )
}
