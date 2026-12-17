import { useEffect, useMemo, useRef } from 'react'
import { Link as RouterLink, useParams } from 'react-router-dom'
import {
  Alert, Box, Card, CardContent, Chip, Divider, Link, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, Tooltip, Typography,
} from '@mui/material'
import IvScatterChart from './IvScatterChart'
import { deskPalette } from '../vol-desk/theme'
import { useOptionPanelChain, useSecondClock } from './useOptionPanel'
import {
  PANEL_ALARM_LABELS, PANEL_LIVE_TTL_MS,
  type OptionQuoteRow, type PanelAlarm,
} from './types'

const digits = (value: number) => (value >= 1000 ? 1 : value >= 100 ? 2 : 3)

function price(value: number | null, scale: number) {
  return value == null ? '—' : value.toFixed(digits(scale))
}

function lots(value: number | null) {
  return value == null ? '—' : String(value)
}

/** Vol in percentage points; the wire format is a fraction. */
function vol(value: number | null) {
  return value == null ? '—' : `${(value * 100).toFixed(2)}%`
}

function age(ms: number) {
  if (!Number.isFinite(ms) || ms < 0) return '0ms'
  if (ms < 1_000) return `${Math.round(ms)}ms`
  if (ms < 60_000) return `${(ms / 1_000).toFixed(1)}s`
  return `${Math.floor(ms / 60_000)}m${Math.floor((ms % 60_000) / 1_000)}s`
}

/** How long ago an event was, from its own time and the browser clock, never negative. */
function elapsed(eventMs: number | null, now: number) {
  return eventMs == null ? 0 : Math.max(0, now - eventMs)
}

function clock(ms: number | null) {
  if (!ms) return '—'
  return new Date(ms).toLocaleTimeString('zh-CN', { hour12: false })
}

/** Age of a book from the exchange time it carries, against the browser clock. */
function bookAge(eventMs: number, now: number) {
  return age(elapsed(eventMs, now))
}

function alarmText(alarm: PanelAlarm) {
  const label = PANEL_ALARM_LABELS[alarm.code] ?? alarm.code
  const detail = alarm.detail ? `：${alarm.detail}` : ''
  const silent = alarm.silentMs != null ? `（已 ${age(alarm.silentMs)} 无行情）` : ''
  return `${label}${silent}${detail}`
}

function side(value: number | null, qty: number, scale: number, tone: string) {
  if (value == null) return <span style={{ color: deskPalette.textSecondary }}>—</span>
  return (
    <span style={{ color: tone, fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
      {price(value, scale)}
      <span style={{ color: deskPalette.textSecondary, fontWeight: 400, marginLeft: 4 }}>
        ×{qty}
      </span>
    </span>
  )
}

function volCell(value: number | null) {
  return (
    <span style={{ fontVariantNumeric: 'tabular-nums', color: value == null ? deskPalette.textSecondary : deskPalette.text }}>
      {vol(value)}
    </span>
  )
}

/** Rows grouped by strike so calls and puts of one strike sit side by side. */
type StrikeRow = { strike: number; call?: OptionQuoteRow; put?: OptionQuoteRow }

function byStrike(rows: OptionQuoteRow[]): StrikeRow[] {
  const map = new Map<number, StrikeRow>()
  for (const row of rows) {
    const entry = map.get(row.strike) ?? { strike: row.strike }
    if (row.call) entry.call = row
    else entry.put = row
    map.set(row.strike, entry)
  }
  return [...map.values()].sort((a, b) => b.strike - a.strike)
}

/** The strike closest to the forward, or null when there is no forward or no strike. */
function nearestStrike(strikes: StrikeRow[], forward: number | null) {
  if (forward == null || strikes.length === 0) return null
  let best = strikes[0].strike
  for (const row of strikes) {
    if (Math.abs(row.strike - forward) < Math.abs(best - forward)) best = row.strike
  }
  return best
}

function OptionSide({ row, scale }: { row: OptionQuoteRow | undefined; scale: number }) {
  if (!row) {
    return <><TableCell colSpan={4} align="center"
      sx={{ color: deskPalette.textSecondary }}>无报价</TableCell></>
  }
  return (
    <>
      <TableCell align="right">{side(row.bid, row.bidQty, scale, deskPalette.buy)}</TableCell>
      <TableCell align="right">{volCell(row.bidVol)}</TableCell>
      <TableCell align="right">{side(row.ask, row.askQty, scale, deskPalette.sell)}</TableCell>
      <TableCell align="right">{volCell(row.askVol)}</TableCell>
    </>
  )
}

/**
 * One product month: the futures book, then every option's best bid and ask
 * with the vol each side implies. Quotes are shown exactly as they are; a
 * crossed or one-sided quote is marked, never dropped.
 */
export default function OptionPanelChain() {
  const { chainId } = useParams<{ chainId: string }>()
  const { chain, receivedAt, error } = useOptionPanelChain(chainId)
  const now = useSecondClock()
  // MUI's stickyHeader scrolls the TableContainer's own div, not the tbody
  const scrollBox = useRef<HTMLDivElement | null>(null)
  const atmRow = useRef<HTMLTableRowElement | null>(null)

  const strikes = useMemo(() => byStrike(chain?.options ?? []), [chain])
  const scale = chain?.futures?.mid ?? chain?.options.find((row) => row.strike > 0)?.strike ?? 1
  // The one-second clock can tick before an event that arrived in the same
  // second, so the age of a fresh event is clamped instead of going negative.
  const staleFor = receivedAt == null ? Number.POSITIVE_INFINITY : Math.max(0, now - receivedAt)
  const stale = receivedAt == null || staleFor > PANEL_LIVE_TTL_MS

  // The strikes near the money are what a trader looks at first, so the table
  // opens with the at-the-money row centred instead of at the highest strike.
  // Only the scroll position moves; no row is hidden or reordered.
  const atmStrike = useMemo(() => nearestStrike(strikes, chain?.futures?.mid ?? null), [strikes, chain])
  useEffect(() => {
    const box = scrollBox.current
    const row = atmRow.current
    if (!box || !row) return
    // centre the at-the-money row in the visible part of the scroll box
    const target = row.offsetTop - box.clientHeight / 2 + row.clientHeight / 2
    box.scrollTop = Math.max(0, target)
  }, [atmStrike, chain?.chainId])

  if (!chain) {
    return (
      <Box data-testid="option-panel-chain">
        <Typography variant="caption" color="text.secondary">期权行情 / 品种月份</Typography>
        <Typography variant="h4" sx={{ mt: 0.5, mb: 2 }}>{chainId}</Typography>
        {error ? <Alert severity="error">{error}</Alert> : (
          <Alert severity="info">还没有这个品种月份的报价，等待运行侧发布。</Alert>
        )}
        <Box sx={{ mt: 2 }}>
          <Link component={RouterLink} to="/option-panel">返回品种月份列表</Link>
        </Box>
      </Box>
    )
  }

  const futures = chain.futures

  return (
    <Box data-testid="option-panel-chain">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="caption" color="text.secondary">
            <Link component={RouterLink} to="/option-panel"
              sx={{ color: deskPalette.textSecondary, textDecoration: 'none' }}>品种月份</Link>
            {' / '}{chain.chainId}
          </Typography>
          <Typography variant="h4" sx={{ mt: 0.5 }}>
            {chain.chainId} 期权报价
          </Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
            到期 {chain.expiryDate} · 剩余 {chain.years.toFixed(4)} 年 · 无风险利率 {(chain.rate * 100).toFixed(2)}%
            · 交易日 {chain.tradingDay ?? '—'}
          </Typography>
        </Box>
        {/* The status row is a fixed height: a stale flag or an alarm must never
            push the chart and the table down while a trader is reading them. */}
        <Box sx={{ minHeight: 32, display: 'flex', alignItems: 'center', justifyContent: 'flex-end' }}>
          <Stack direction="row" spacing={1} alignItems="center"
            sx={{ flexWrap: 'wrap', justifyContent: 'flex-end', rowGap: 0.5 }}>
            <Chip size="small" label={stale ? `未更新 ${age(staleFor)}` : `实时 · ${age(staleFor)}`}
              sx={{
                bgcolor: stale ? deskPalette.warnSoft : deskPalette.buySoft,
                color: stale ? deskPalette.warn : deskPalette.buy, fontWeight: 600,
              }} />
            <Chip size="small" variant="outlined" label={`版本 ${chain.version}`} />
            <Chip size="small" variant="outlined"
              label={chain.expectedTicks ? '交易时段 · 应有行情' : '非交易时段'} />
            {stale && (
              <Tooltip title="运行侧已停止发布快照，下表显示的是最后一次数据，不是当前盘口">
                <Chip size="small" data-testid="panel-stale-chip" label="数据未更新"
                  sx={{ bgcolor: deskPalette.warnSoft, color: deskPalette.warn, fontWeight: 700 }} />
              </Tooltip>
            )}
            {chain.alarms.map((alarm, index) => (
              <Tooltip key={`${alarm.code}-${alarm.chainId ?? ''}-${index}`} title={alarmText(alarm)}>
                <Chip size="small" data-testid={`panel-alarm-${alarm.code}`}
                  label={PANEL_ALARM_LABELS[alarm.code] ?? alarm.code}
                  sx={{
                    bgcolor: alarm.code === 'FUTURES_FEED_LOST'
                      ? deskPalette.warnSoft : deskPalette.sellSoft,
                    color: alarm.code === 'FUTURES_FEED_LOST'
                      ? deskPalette.warn : deskPalette.sell,
                    fontWeight: 700,
                  }} />
              </Tooltip>
            ))}
          </Stack>
        </Box>
      </Stack>

      <Card variant="outlined" sx={{ borderColor: deskPalette.border, mb: 2 }}>
        <CardContent>
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} alignItems="flex-start">
            <Box sx={{ minWidth: 220 }}>
              <Typography variant="caption" color="text.secondary">期货（标的）</Typography>
              <Typography variant="h6" sx={{ mt: 0.5 }}>{futures?.instrumentId ?? chain.chainId}</Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">买价 / 卖价</Typography>
              <Typography variant="h6" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                <span style={{ color: deskPalette.buy }}>{price(futures?.bid ?? null, scale)}</span>
                {' / '}
                <span style={{ color: deskPalette.sell }}>{price(futures?.ask ?? null, scale)}</span>
              </Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">中间价（IV 基准）</Typography>
              <Typography variant="h6" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {price(futures?.mid ?? null, scale)}
              </Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">最新 / 成交量 / 持仓</Typography>
              <Typography variant="body1" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {price(futures?.last ?? null, scale)} / {lots(futures?.volume ?? null)} / {lots(futures?.openInterest ?? null)}
              </Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">盘口时间 / 龄</Typography>
              <Typography variant="body1" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {clock(futures?.eventTimeMs ?? null)} · {bookAge(futures?.eventTimeMs ?? 0, now)}
              </Typography>
            </Box>
          </Stack>
        </CardContent>
      </Card>

      <Card variant="outlined" sx={{ borderColor: deskPalette.border, mb: 2 }}>
        <CardContent>
          <IvScatterChart rows={chain.options} forward={chain.futures?.mid ?? null}
            fit={chain.fit ?? null} center={chain.center ?? null} />
        </CardContent>
      </Card>

      <Card variant="outlined" sx={{ borderColor: deskPalette.border }}>
        <CardContent sx={{ p: 0 }}>
          <TableContainer ref={scrollBox}
            data-testid="panel-table-scroll"
            sx={{
              // the whole chain is present; the view starts at the money and
              // the trader scrolls for the rest
              maxHeight: 560,
              '& .MuiTableHead-root': { bgcolor: '#f8fafc' },
            }}>
            <Table size="small" stickyHeader>
              <TableHead>
                <TableRow>
                  <TableCell colSpan={4} align="center">看涨 Call</TableCell>
                  <TableCell align="center" sx={{ bgcolor: '#f8fafc', fontWeight: 700 }}>行权价</TableCell>
                  <TableCell colSpan={4} align="center">看跌 Put</TableCell>
                </TableRow>
                <TableRow sx={{ bgcolor: '#f8fafc' }}>
                  <TableCell align="right">买价</TableCell>
                  <TableCell align="right">买 IV</TableCell>
                  <TableCell align="right">卖价</TableCell>
                  <TableCell align="right">卖 IV</TableCell>
                  <TableCell align="center" />
                  <TableCell align="right">买价</TableCell>
                  <TableCell align="right">买 IV</TableCell>
                  <TableCell align="right">卖价</TableCell>
                  <TableCell align="right">卖 IV</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {strikes.map((row) => {
                  const atTheMoney = row.strike === atmStrike
                  const crossed = row.call?.crossed || row.put?.crossed
                  // the newer side's book age; the two sides of a strike usually arrive together
                  const rowAge = Math.min(
                    row.call ? elapsed(row.call.eventTimeMs, now) : Number.POSITIVE_INFINITY,
                    row.put ? elapsed(row.put.eventTimeMs, now) : Number.POSITIVE_INFINITY)
                  return (
                    <TableRow key={row.strike} hover ref={atTheMoney ? atmRow : undefined}
                      sx={atTheMoney ? { bgcolor: deskPalette.primarySoft } : undefined}>
                      <OptionSide row={row.call} scale={scale} />
                      <TableCell align="center"
                        sx={{ fontWeight: atTheMoney ? 700 : 600, fontVariantNumeric: 'tabular-nums',
                          bgcolor: atTheMoney ? deskPalette.primarySoft : '#fbfcfe' }}>
                        {row.strike}
                        {crossed && (
                          <Chip size="small" label="交叉" data-testid="panel-crossed"
                            sx={{ ml: 0.5, height: 18, bgcolor: deskPalette.warnSoft, color: deskPalette.warn }} />
                        )}
                        <Typography variant="caption" display="block"
                          sx={{ color: rowAge > 60_000 ? deskPalette.warn : deskPalette.textSecondary,
                            fontWeight: 400, fontSize: 11 }}>
                          龄 {age(rowAge)}
                        </Typography>
                      </TableCell>
                      <OptionSide row={row.put} scale={scale} />
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          </TableContainer>
        </CardContent>
      </Card>

      <Divider sx={{ my: 2 }} />
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} sx={{ mb: 1 }}>
        <Box>
          <Typography variant="caption" color="text.secondary">行情连接</Typography>
          <Typography variant="body2">
            {chain.feed.state} · 第 {chain.feed.sessions} 次会话
            {chain.feed.lastError ? ` · ${chain.feed.lastError}` : ''}
          </Typography>
        </Box>
        <Box>
          <Typography variant="caption" color="text.secondary">首屏快照</Typography>
          <Typography variant="body2">
            {chain.bootstrap.atMs == null ? '无' : `${new Date(chain.bootstrap.atMs).toLocaleTimeString('zh-CN', { hour12: false })} · ${chain.bootstrap.millis}ms`}
            {` · Redis ${chain.bootstrap.redisContracts} 张`}
            {chain.bootstrap.error ? ` · ${chain.bootstrap.error}` : ''}
          </Typography>
        </Box>
        <Box>
          <Typography variant="caption" color="text.secondary">首屏比对</Typography>
          <Typography variant="body2">
            以 Redis 为准 {chain.bootstrap.redisKept} · 推送更新 {chain.bootstrap.feedNewer}
            {' · '}一致 {chain.bootstrap.sameBook} · 仅推送 {chain.bootstrap.onlyFeed}
          </Typography>
        </Box>
      </Stack>
    </Box>
  )
}
