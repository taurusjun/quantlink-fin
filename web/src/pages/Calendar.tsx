import { useEffect, useState } from 'react'
import { apiGet, apiPut } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import { alpha, useTheme } from '@mui/material/styles'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Divider,
  IconButton,
  Stack,
  TextField,
  Tooltip,
  Typography,
} from '@mui/material'
import ChevronLeftIcon from '@mui/icons-material/ChevronLeft'
import ChevronRightIcon from '@mui/icons-material/ChevronRight'
import EventAvailableIcon from '@mui/icons-material/EventAvailable'
import NightsStayIcon from '@mui/icons-material/NightsStay'

type CalendarStatus = {
  available: boolean
  error: string
  today: string
  todayTradingDay: boolean
  nextTradingDay: string
  nextGapDays: number | null
  nightSessionOk: boolean
  firstDay: string
  lastDay: string
  totalDays: number
  expired: boolean
}

type CalendarDay = {
  date: string
  trading: boolean
  weekend: boolean
  holiday: boolean
  today: boolean
  past: boolean
}

type CalendarMonth = { year: number; month: number; days: CalendarDay[] }
type UpcomingDay = { date: string; weekday: string }

type TradingSession = {
  session_type: 'DAY' | 'NIGHT'
  start_time: string
  end_time: string
}

const defaultSessions: TradingSession[] = [
  { session_type: 'DAY', start_time: '09:00', end_time: '15:00' },
  { session_type: 'NIGHT', start_time: '21:00', end_time: '02:30' },
]

const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

function dateLabel(value: string) {
  const date = new Date(`${value}T00:00:00`)
  return `${date.getMonth() + 1}月${date.getDate()}日`
}

function weekdayLabel(value: string) {
  return weekdays[(new Date(`${value}T00:00:00`).getDay() + 6) % 7]
}

export default function Calendar() {
  const theme = useTheme()
  const now = new Date()
  const [year, setYear] = useState(now.getFullYear())
  const [month, setMonth] = useState(now.getMonth() + 1)
  const [status, setStatus] = useState<CalendarStatus | null>(null)
  const [view, setView] = useState<CalendarMonth | null>(null)
  const [upcoming, setUpcoming] = useState<UpcomingDay[]>([])
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)
  const [sessionInstrument, setSessionInstrument] = useState('au2612')
  const [sessions, setSessions] = useState<TradingSession[]>(defaultSessions)
  const [sessionBusy, setSessionBusy] = useState(false)
  const [sessionMessage, setSessionMessage] = useState('')

  const loadSessions = (instrument: string) => {
    setSessionBusy(true)
    setSessionMessage('')
    apiGet<TradingSession[]>(`/api/v1/instruments/${encodeURIComponent(instrument)}/sessions`)
      .then((rows) => {
        const normalized = ['DAY', 'NIGHT'].map((type) => {
          const found = rows.find((row) => row.session_type === type)
          return found ?? defaultSessions.find((row) => row.session_type === type)!
        })
        setSessions(normalized)
      })
      .catch((ex) => setSessionMessage(ex instanceof Error ? ex.message : '时段加载失败'))
      .finally(() => setSessionBusy(false))
  }

  const saveSessions = async () => {
    setSessionBusy(true)
    setSessionMessage('')
    try {
      await apiPut(`/api/v1/instruments/${encodeURIComponent(sessionInstrument)}/sessions`,
        sessions.map((row) => ({
          sessionType: row.session_type,
          startTime: row.start_time,
          endTime: row.end_time,
        })))
      setSessionMessage('交易时段已保存')
    } catch (ex) {
      setSessionMessage(ex instanceof Error ? ex.message : '交易时段保存失败')
    } finally {
      setSessionBusy(false)
    }
  }

  useEffect(() => {
    loadSessions('au2612')
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    let cancelled = false
    Promise.all([
      apiGet<CalendarStatus>('/api/v1/calendar/status'),
      apiGet<CalendarMonth>(`/api/v1/calendar/month?year=${year}&month=${month}`),
      apiGet<UpcomingDay[]>('/api/v1/calendar/upcoming?limit=12'),
    ])
      .then(([nextStatus, nextView, nextUpcoming]) => {
        if (cancelled) return
        setStatus(nextStatus)
        setView(nextView)
        setUpcoming(nextUpcoming)
        setError('')
      })
      .catch((ex) => {
        if (!cancelled) setError(ex instanceof Error ? ex.message : '加载交易日历失败')
      })
      .finally(() => { if (!cancelled) setLoading(false) })
    return () => { cancelled = true }
  }, [year, month])

  const shiftMonth = (delta: number) => {
    const next = new Date(year, month - 1 + delta, 1)
    setYear(next.getFullYear())
    setMonth(next.getMonth() + 1)
  }

  if (loading && !status) return <PageSkeleton cards={4} />

  const firstWeekday = view ? (new Date(year, month - 1, 1).getDay() + 6) % 7 : 0
  const blanks = Array.from({ length: firstWeekday }, (_, i) => i)
  const tradingCount = view?.days.filter((day) => day.trading).length ?? 0

  return (
    <Stack spacing={2} data-testid="calendar-page">
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1.5}>
        <Box>
          <Typography variant="h5">交易日历</Typography>
          <Typography variant="caption" color="text.secondary">
            交易所交易日、夜盘与下一交易日
          </Typography>
        </Box>
        {status && (
          <Chip
            size="small"
            variant="outlined"
            label={`${status.firstDay} ~ ${status.lastDay} · ${status.totalDays} 个交易日`}
          />
        )}
      </Stack>

      {error && <Alert severity="error">{error}</Alert>}
      {status && !status.available && <Alert severity="error">交易日历不可用：{status.error}</Alert>}
      {status?.expired && (
        <Alert severity="error">交易日历已过期：最后一天 {status.lastDay}，请更新日历</Alert>
      )}

      {status && (
        <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', md: '1.3fr 1fr 1fr' }, gap: 1.5 }}>
          <Card
            variant="outlined"
            sx={{
              background: status.todayTradingDay
                ? `linear-gradient(135deg, ${alpha(theme.palette.success.main, 0.18)}, ${alpha(theme.palette.success.main, 0.03)})`
                : `linear-gradient(135deg, ${alpha(theme.palette.warning.main, 0.16)}, ${alpha(theme.palette.warning.main, 0.02)})`,
            }}
          >
            <CardContent>
              <Stack direction="row" spacing={1} alignItems="center">
                <EventAvailableIcon color={status.todayTradingDay ? 'success' : 'warning'} />
                <Typography variant="caption" color="text.secondary">今天</Typography>
              </Stack>
              <Typography sx={{ mt: 1, fontSize: 28, fontWeight: 700 }}>
                {dateLabel(status.today)} · {weekdayLabel(status.today)}
              </Typography>
              <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
                <Chip
                  size="small"
                  color={status.todayTradingDay ? 'success' : 'warning'}
                  label={status.todayTradingDay ? '交易日' : '休市'}
                />
                <Chip
                  size="small"
                  icon={<NightsStayIcon />}
                  color={status.nightSessionOk ? 'success' : 'default'}
                  variant="outlined"
                  label={status.nightSessionOk ? '夜盘允许' : '夜盘取消'}
                />
              </Stack>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="caption" color="text.secondary">下一交易日</Typography>
              <Typography sx={{ mt: 1, fontSize: 26, fontWeight: 700 }}>
                {status.nextTradingDay ? dateLabel(status.nextTradingDay) : '无'}
              </Typography>
              <Typography variant="body2" color="text.secondary">
                {status.nextTradingDay ? weekdayLabel(status.nextTradingDay) : '—'}
                {status.nextGapDays != null ? ` · ${status.nextGapDays} 天后` : ''}
              </Typography>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="caption" color="text.secondary">本月交易日</Typography>
              <Typography sx={{ mt: 1, fontSize: 26, fontWeight: 700 }}>{tradingCount} 天</Typography>
              <Typography variant="body2" color="text.secondary">
                {year} 年 {month} 月
              </Typography>
            </CardContent>
          </Card>
        </Box>
      )}

      <Card variant="outlined">
        <CardContent>
          <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
            alignItems={{ xs: 'stretch', md: 'center' }} spacing={1.5} sx={{ mb: 1.5 }}>
            <Box>
              <Typography variant="subtitle2">交易时段</Typography>
              <Typography variant="caption" color="text.secondary">
                日盘/夜盘时间用于订单风控与收盘任务；按日期取消夜盘需使用 session override。
              </Typography>
            </Box>
            <Stack direction="row" spacing={1}>
              <TextField size="small" label="合约" value={sessionInstrument}
                onChange={(event) => setSessionInstrument(event.target.value)} sx={{ width: 140 }} />
              <Button size="small" variant="outlined" disabled={sessionBusy}
                onClick={() => loadSessions(sessionInstrument)}>查询</Button>
              <Button size="small" variant="contained" disabled={sessionBusy}
                onClick={() => void saveSessions()}>保存</Button>
            </Stack>
          </Stack>
          <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', md: 'repeat(2, 1fr)' }, gap: 1.5 }}>
            {sessions.map((session, index) => (
              <Box key={session.session_type} sx={{ p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1.5 }}>
                <Chip size="small" label={session.session_type === 'DAY' ? '日盘' : '夜盘'}
                  color={session.session_type === 'DAY' ? 'success' : 'default'} sx={{ mb: 1 }} />
                <Stack direction="row" spacing={1}>
                  <TextField size="small" type="time" label="开始" value={session.start_time}
                    onChange={(event) => setSessions((current) => current.map((row, rowIndex) =>
                      rowIndex === index ? { ...row, start_time: event.target.value } : row))}
                    InputLabelProps={{ shrink: true }} fullWidth />
                  <TextField size="small" type="time" label="结束" value={session.end_time}
                    onChange={(event) => setSessions((current) => current.map((row, rowIndex) =>
                      rowIndex === index ? { ...row, end_time: event.target.value } : row))}
                    InputLabelProps={{ shrink: true }} fullWidth />
                </Stack>
              </Box>
            ))}
          </Box>
          {sessionMessage && <Alert severity={sessionMessage.includes('失败') ? 'error' : 'success'}
            sx={{ mt: 1.5 }}>{sessionMessage}</Alert>}
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent sx={{ p: { xs: 1.5, md: 2 } }}>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1.5 }}>
            <Stack direction="row" spacing={0.5} alignItems="center">
              <IconButton size="small" aria-label="上个月" onClick={() => shiftMonth(-1)}><ChevronLeftIcon /></IconButton>
              <Typography variant="h6" sx={{ minWidth: 130, textAlign: 'center' }}>
                {year} 年 {month} 月
              </Typography>
              <IconButton size="small" aria-label="下个月" onClick={() => shiftMonth(1)}><ChevronRightIcon /></IconButton>
              <Button size="small" onClick={() => {
                setYear(now.getFullYear())
                setMonth(now.getMonth() + 1)
              }}>回到本月</Button>
            </Stack>
            <Stack direction="row" spacing={1} sx={{ display: { xs: 'none', sm: 'flex' } }}>
              <Chip size="small" variant="outlined" color="success" label="交易日" />
              <Chip size="small" variant="outlined" color="warning" label="休市" />
              <Chip size="small" variant="outlined" label="周末" />
            </Stack>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(7, minmax(0, 1fr))', gap: 0.75 }}>
            {weekdays.map((day) => (
              <Typography key={day} variant="caption" align="center" color="text.secondary" sx={{ py: 0.5 }}>
                {day}
              </Typography>
            ))}
            {blanks.map((i) => <Box key={`blank-${i}`} sx={{ minHeight: { xs: 58, md: 76 } }} />)}
            {view?.days.map((day) => (
              <Tooltip key={day.date} title={
                `${day.date} · ${day.trading ? '交易日' : day.weekend ? '周末' : '休市'}`
              }>
                <Box
                  sx={{
                    minHeight: { xs: 58, md: 76 },
                    borderRadius: 1.5,
                    p: { xs: 0.6, md: 1 },
                    border: 1,
                    borderColor: day.today ? 'primary.main' : 'divider',
                    bgcolor: day.trading
                      ? alpha(theme.palette.success.main, day.today ? 0.18 : 0.07)
                      : day.weekend
                        ? alpha(theme.palette.text.disabled, 0.05)
                        : alpha(theme.palette.warning.main, 0.08),
                    opacity: day.past && !day.today ? 0.55 : 1,
                    transition: 'transform 120ms ease, box-shadow 120ms ease',
                    '&:hover': { transform: 'translateY(-1px)', boxShadow: 2 },
                    boxShadow: day.today ? 1 : 0,
                  }}
                >
                  <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
                    <Typography
                      variant="body2"
                      sx={{
                        fontWeight: day.today ? 800 : 600,
                        color: day.today ? 'primary.main' : 'text.primary',
                      }}
                    >
                      {new Date(`${day.date}T00:00:00`).getDate()}
                    </Typography>
                    {day.today && <Chip size="small" color="primary" label="今天" sx={{ height: 18, fontSize: 10 }} />}
                  </Stack>
                  {day.trading ? (
                    <Typography variant="caption" color="success.main" sx={{ fontWeight: 600 }}>交易</Typography>
                  ) : (
                    <Typography variant="caption" color={day.weekend ? 'text.disabled' : 'warning.main'}>
                      {day.weekend ? '周末' : '休市'}
                    </Typography>
                  )}
                </Box>
              </Tooltip>
            ))}
          </Box>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1.5 }}>接下来的交易日</Typography>
          <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'repeat(2, 1fr)', sm: 'repeat(3, 1fr)', md: 'repeat(6, 1fr)' }, gap: 1 }}>
            {upcoming.map((day) => (
              <Box key={day.date} sx={{ p: 1.25, borderRadius: 1.5, border: 1, borderColor: 'divider' }}>
                <Typography variant="caption" color="text.secondary">{weekdayLabel(day.date)}</Typography>
                <Typography sx={{ fontSize: 18, fontWeight: 700 }}>{dateLabel(day.date)}</Typography>
                <Typography variant="caption" color="text.secondary">{day.date}</Typography>
              </Box>
            ))}
            {upcoming.length === 0 && (
              <Typography variant="body2" color="text.secondary">日历中没有后续交易日</Typography>
            )}
          </Box>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1.5 }}>
            夜盘规则：今天是交易日且下一交易日距今 ≤ 3 自然日才允许夜盘。
          </Typography>
        </CardContent>
      </Card>
    </Stack>
  )
}
