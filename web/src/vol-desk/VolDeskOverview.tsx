import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link as RouterLink, useNavigate } from 'react-router-dom'
import {
  Alert, Box, Button, Card, CardContent, Chip, CircularProgress, Divider, Link,
  Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography,
} from '@mui/material'
import { fetchOverview } from './api'
import { deskPalette } from './theme'
import type { DeskOverview, DeskRow, OpenState } from './types'

const REFRESH_MS = 15_000

const stateLabel: Record<OpenState, string> = {
  PENDING_CONFIRM: '待确认',
  WATCHING: '观察中',
  BLOCKED: '禁开仓',
  NOT_RUNNING: '未运行',
}

function stateTone(state: OpenState) {
  if (state === 'PENDING_CONFIRM') return { bg: deskPalette.primarySoft, fg: deskPalette.primaryDark }
  if (state === 'WATCHING') return { bg: '#eef1f5', fg: deskPalette.textSecondary }
  if (state === 'BLOCKED') return { bg: deskPalette.sellSoft, fg: deskPalette.sell }
  return { bg: '#eef1f5', fg: deskPalette.textSecondary }
}

function num(value: number | null | undefined, digits = 1, signed = false) {
  if (value == null || !Number.isFinite(value)) return '—'
  const text = value.toFixed(digits)
  return signed && value > 0 ? `+${text}` : text
}

function opportunityCount(row: DeskRow) {
  if (row.buyOpportunities == null && row.sellOpportunities == null) return '—'
  return `${row.buyOpportunities ?? 0} / ${row.sellOpportunities ?? 0}`
}

export default function VolDeskOverview() {
  const navigate = useNavigate()
  const [data, setData] = useState<DeskOverview | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [productFilter, setProductFilter] = useState('ALL')
  const [stateFilter, setStateFilter] = useState('ALL')

  const load = useCallback(() => {
    setError('')
    fetchOverview()
      .then(setData)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '策略总览加载失败'))
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    load()
    // First-paint refresh only. Live values arrive over the WebSocket; this
    // interval is a safety net for a desk without a runner event stream.
    const timer = window.setInterval(load, REFRESH_MS)
    return () => window.clearInterval(timer)
  }, [load])

  const allRows = data?.rows ?? []
  const products = useMemo(
    () => [...new Set(allRows.map((row) => row.product))].sort(), [allRows])
  const rows = useMemo(() => allRows.filter((row) =>
    (productFilter === 'ALL' || row.product === productFilter)
    && (stateFilter === 'ALL' || row.openState === stateFilter)), [allRows, productFilter, stateFilter])
  const liveCount = useMemo(() => rows.filter((row) => !row.stale).length, [rows])

  return (
    <Box data-testid="vol-desk-overview">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="caption" color="text.secondary">工作台 / 总览</Typography>
          <Typography variant="h4" sx={{ mt: 0.5 }}>策略总览</Typography>
        </Box>
        <Chip size="small" label="01 / 02"
          sx={{ bgcolor: deskPalette.primarySoft, color: deskPalette.primaryDark, fontWeight: 700 }} />
      </Stack>

      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError('')}>{error}</Alert>}

      <Box sx={{ display: 'grid', gap: 16, mb: 20,
        gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(4, 1fr)' } }}>
        <Metric label="接入品种" value={String(data?.products ?? 0)}
          hint={(data?.productNames ?? []).join('、') || '等待运行体'} />
        <Metric label="监控到期月" value={String(data?.expiries ?? 0)} hint="按真实到期日分组" />
        <Metric label="待确认机会" value={String(data?.pendingOpportunities ?? 0)}
          hint="仅展示通过行情检查的机会"
          tone={(data?.pendingOpportunities ?? 0) > 0 ? deskPalette.primaryDark : undefined} />
        <Metric label="风险提示" value={String(data?.riskHints ?? 0)}
          hint={data?.risks?.length ? `${data.risks[0].product} · ${data.risks[0].expiry} · 禁开仓`
            : '无'}
          tone={(data?.riskHints ?? 0) > 0 ? deskPalette.sell : undefined} />
      </Box>

      <Card variant="outlined"
        sx={{ borderColor: deskPalette.border, borderRadius: 3, mb: 20 }}>
        <CardContent sx={{ pb: 1 }}>
          <Stack direction="row" alignItems="center" justifyContent="space-between" spacing={2}>
            <Typography variant="h6" sx={{ fontSize: 20 }}>品种 × 到期月</Typography>
            <Stack direction="row" spacing={1} alignItems="center">
              <Button size="small" data-testid="vol-desk-product-filter"
                variant={productFilter === 'ALL' ? 'contained' : 'outlined'}
                onClick={() => setProductFilter('ALL')}>全部品种</Button>
              {products.filter((product) => product !== productFilter).slice(0, 3).map((product) => (
                <Button key={product} size="small" variant="outlined"
                  onClick={() => setProductFilter(product)}>{product}</Button>
              ))}
              <Button size="small" data-testid="vol-desk-state-filter"
                variant={stateFilter === 'ALL' ? 'contained' : 'outlined'}
                onClick={() => setStateFilter('ALL')}>全部状态</Button>
              <Button size="small" data-testid="vol-desk-filter-pending"
                variant={stateFilter === 'PENDING_CONFIRM' ? 'contained' : 'outlined'}
                onClick={() => setStateFilter('PENDING_CONFIRM')}>待确认</Button>
              <Button size="small" data-testid="vol-desk-filter-blocked"
                variant={stateFilter === 'BLOCKED' ? 'contained' : 'outlined'}
                onClick={() => setStateFilter('BLOCKED')}>禁开仓</Button>
              <Button size="small" onClick={load}>刷新</Button>
            </Stack>
          </Stack>
        </CardContent>
        {loading ? (
          <Stack alignItems="center" sx={{ py: 6 }}><CircularProgress size={26} /></Stack>
        ) : (
          <Table data-testid="vol-desk-matrix">
            <TableHead>
              <TableRow>
                <TableCell>品种</TableCell>
                <TableCell>月份</TableCell>
                <TableCell>期权到期日</TableCell>
                <TableCell>曲线 / Band</TableCell>
                <TableCell>买 / 卖机会</TableCell>
                <TableCell align="right">净 Δ（手）</TableCell>
                <TableCell>开仓状态</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => {
                const tone = stateTone(row.openState)
                const bandMissing = row.bandStatus != null && row.bandStatus !== 'OK'
                return (
                  <TableRow key={`${row.strategyId}-${row.expiry}`} hover
                    data-testid={`vol-desk-row-${row.product}-${row.expiry}`}
                    sx={row.openState === 'PENDING_CONFIRM'
                      ? { bgcolor: 'rgba(31,95,196,0.045)' } : undefined}>
                    <TableCell>
                      <Typography variant="body2" fontWeight={700}>{row.product} {row.productName}</Typography>
                    </TableCell>
                    <TableCell>{row.expiry}</TableCell>
                    <TableCell>{row.expiryDate ?? '—'}</TableCell>
                    <TableCell>
                      <Typography variant="body2"
                        color={row.curveStatus === 'INSUFFICIENT' ? deskPalette.sell
                          : row.curveStatus === 'OK' ? deskPalette.buy : deskPalette.textSecondary}>
                        {row.curveStatus === 'OK' ? '正常' : row.curveStatus === 'INSUFFICIENT'
                          ? '样本不足' : (row.curveStatus ?? '—')}
                        {' / '}
                        <Box component="span"
                          sx={{ color: bandMissing ? deskPalette.sell : deskPalette.buy }}>
                          {row.bandStatus === 'OK' ? '可用' : row.bandStatus === 'MISSING' ? '缺失'
                            : row.bandStatus === 'STALE' ? '过期' : (row.bandStatus ?? '—')}
                        </Box>
                      </Typography>
                    </TableCell>
                    <TableCell>{opportunityCount(row)}</TableCell>
                    <TableCell align="right">{num(row.netDeltaLots, 1, true)}</TableCell>
                    <TableCell>
                      <Chip size="small" label={stateLabel[row.openState] ?? row.openState}
                        sx={{ bgcolor: tone.bg, color: tone.fg }} />
                      {row.stale && (
                        <Chip size="small" label="STALE" variant="outlined" sx={{ ml: 1 }} />
                      )}
                    </TableCell>
                    <TableCell align="right">
                      <Link component="button" variant="body2" fontWeight={700}
                        onClick={() => navigate(`/vol-desk/${row.strategyId}/${row.expiry}`)}>
                        进入 ›
                      </Link>
                    </TableCell>
                  </TableRow>
                )
              })}
              {!rows.length && (
                <TableRow><TableCell colSpan={8}>
                  没有 carry_vol 策略。先创建策略并部署到 SimVenue。
                </TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        )}
      </Card>

      <Box sx={{ display: 'grid', gap: 20, gridTemplateColumns: { xs: '1fr', lg: '1.4fr 1fr' } }}>
        <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}>
          <CardContent>
            <Typography variant="h6" sx={{ fontSize: 19, mb: 1 }}>待确认机会</Typography>
            {(data?.opportunities ?? []).map((row) => (
              <Box key={`${row.strategyId}-${row.expiry}-${row.instrumentId}`}
                sx={{ borderTop: `1px solid ${deskPalette.border}`, py: 1.2 }}>
                <Link component={RouterLink}
                  to={`/vol-desk/${row.strategyId}/${row.expiry}?contract=${row.instrumentId}`}
                  fontWeight={700}>
                  {row.product} {row.expiry} · {row.code}
                </Link>
                <Stack direction="row" spacing={2} alignItems="center">
                  <Typography variant="body2" color="text.secondary">
                    {row.side === 'BUY' ? '买入候选' : '卖出候选'}
                    {' / '}{row.side === 'BUY' ? 'Ask' : 'Bid'} {num(row.price, 1)}
                    {' / '}{row.side === 'BUY' ? '买价上限' : '卖价下限'} {num(row.limit, 1)}
                  </Typography>
                  <Chip size="small" label={`版本 ${versionOf(rows, row.strategyId)}`} />
                </Stack>
              </Box>
            ))}
            {!(data?.opportunities ?? []).length && (
              <Typography variant="body2" color="text.secondary">
                当前没有通过行情检查的机会。
              </Typography>
            )}
          </CardContent>
        </Card>

        <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}
          data-testid="vol-desk-risks">
          <CardContent>
            <Typography variant="h6" sx={{ fontSize: 19, mb: 1 }}>风险与暂停</Typography>
            {(data?.risks ?? []).map((row) => (
              <Box key={`${row.strategyId}-${row.expiry}`}
                sx={{ borderTop: `1px solid ${deskPalette.border}`, py: 1.2 }}>
                <Stack direction="row" spacing={1} alignItems="center">
                  <Chip size="small" label="禁开仓"
                    sx={{ bgcolor: deskPalette.sellSoft, color: deskPalette.sell }} />
                  <Typography variant="body2" fontWeight={700}>
                    {row.product} {row.expiry}
                  </Typography>
                </Stack>
                <Typography variant="caption" color="text.secondary">
                  {blockReasonLabel(row.blockReasons)}
                </Typography>
              </Box>
            ))}
            {!(data?.risks ?? []).length && (
              <Typography variant="body2" color="text.secondary">没有禁开仓的到期月。</Typography>
            )}
            <Divider sx={{ my: 1.5 }} />
            <Typography variant="caption" color="text.secondary">
              可查看盘口；减仓与对冲独立检查。
            </Typography>
          </CardContent>
        </Card>
      </Box>

      <Stack direction="row" spacing={2} sx={{ mt: 2 }}>
        <Typography variant="caption" color="text.secondary">
          点击任意「进入」打开该品种与到期月；切换时不继承上一页的编辑草稿。
        </Typography>
        <Box sx={{ flex: 1 }} />
        <Typography variant="caption" color="text.secondary" data-testid="vol-desk-live">
          {liveCount}/{rows.length} 个到期月来自实时快照
          {' · 快照 '}{data ? new Date(data.asOf).toLocaleTimeString('zh-CN') : '—'}
        </Typography>
      </Stack>
    </Box>
  )
}

function versionOf(rows: DeskRow[], strategyId: string) {
  return rows.find((row) => row.strategyId === strategyId)?.version ?? '—'
}

export function blockReasonLabel(reasons: string[]) {
  if (!reasons?.length) return '运行体未说明原因'
  const map: Record<string, string> = {
    BAND_MISSING: 'Band 缺失',
    BAND_STALE: 'Band 过期',
    CURVE_INSUFFICIENT: '曲线样本不足',
    UNDERLYING_STALE: '标的行情过期',
    UNDERLYING_NO_QUOTE: '标的无报价',
    RUNNER_NOT_RUNNING: '运行体未运行',
  }
  return reasons.map((reason) => map[reason] ?? reason).join(' · ')
}

function Metric({ label, value, hint, tone }: {
  label: string
  value: string
  hint?: string
  tone?: string
}) {
  return (
    <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}>
      <CardContent>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant="h4" sx={{ fontSize: 32, mt: 0.5, color: tone }}>{value}</Typography>
        {hint && (
          <Typography variant="caption" color="text.secondary" sx={{ mt: 0.5, display: 'block' }}>
            {hint}
          </Typography>
        )}
      </CardContent>
    </Card>
  )
}
