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
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  FormControlLabel,
  IconButton,
  MenuItem,
  Stack,
  Switch,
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

type InstrumentOption = {
  id: string
  exchange: string
  instrument_type: string
  active: boolean
}

type DaySession = {
  type: 'DAY' | 'NIGHT'
  enabled: boolean
  start: string
  end: string
}

type DayEdit = {
  date: string
  rows: DaySession[]
}

type QuerySchedule = {
  enabled: boolean
  dayClose: string
  nightClose: string
}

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
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const [sessionInstrument, setSessionInstrument] = useState('')
  const [sessions, setSessions] = useState<TradingSession[]>(defaultSessions)
  const [sessionBusy, setSessionBusy] = useState(false)
  const [sessionMessage, setSessionMessage] = useState('')
  const [overrideDate, setOverrideDate] = useState(new Date().toISOString().slice(0, 10))
  const [overrideType, setOverrideType] = useState<'DAY' | 'NIGHT'>('NIGHT')
  const [overrideEnabled, setOverrideEnabled] = useState(true)
  const [overrideStart, setOverrideStart] = useState('')
  const [overrideEnd, setOverrideEnd] = useState('')
  const [overrideReason, setOverrideReason] = useState('')
  const [overrides, setOverrides] = useState<Record<string, Record<string, unknown>>>({})
  const [dayEdit, setDayEdit] = useState<DayEdit | null>(null)
  const [querySchedule, setQuerySchedule] = useState<QuerySchedule>({
    enabled: true,
    dayClose: '15:00',
    nightClose: '02:30',
  })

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

  useEffect(() => {
    if (!sessionInstrument || !overrideDate) return
    apiGet<Array<Record<string, unknown>>>(
      `/api/v1/instruments/${encodeURIComponent(sessionInstrument)}/sessions/overrides`
      + `?from=${overrideDate}&to=${overrideDate}`)
      .then((rows) => {
        const row = rows.find((item) => item.session_type === overrideType)
        setOverrideEnabled(row ? row.enabled !== false : true)
        setOverrideStart(row?.start_time ? String(row.start_time) : '')
        setOverrideEnd(row?.end_time ? String(row.end_time) : '')
        setOverrideReason(row?.reason ? String(row.reason) : '')
      })
      .catch(() => {
        setOverrideEnabled(true)
        setOverrideStart('')
        setOverrideEnd('')
        setOverrideReason('')
      })
  }, [sessionInstrument, overrideDate, overrideType])

  const saveOverride = async () => {
    if (!sessionInstrument) return
    setSessionBusy(true)
    setSessionMessage('')
    try {
      await apiPut(
        `/api/v1/instruments/${encodeURIComponent(sessionInstrument)}/sessions/overrides`
        + `/${overrideDate}/${overrideType}`,
        {
          enabled: overrideEnabled,
          startTime: overrideStart || null,
          endTime: overrideEnd || null,
          reason: overrideReason,
        })
      setSessionMessage(`${overrideDate} ${overrideType === 'DAY' ? '日盘' : '夜盘'}`
        + `${overrideEnabled ? '已启用' : '已取消'}`)
    } catch (ex) {
      setSessionMessage(ex instanceof Error ? ex.message : '按日覆盖保存失败')
    } finally {
      setSessionBusy(false)
    }
  }

  useEffect(() => {
    if (!sessionInstrument || !view?.days.length) return
    const from = view.days[0].date
    const to = view.days[view.days.length - 1].date
    apiGet<Array<Record<string, unknown>>>(
      `/api/v1/instruments/${encodeURIComponent(sessionInstrument)}/sessions/overrides`
      + `?from=${from}&to=${to}`)
      .then((rows) => {
        const map: Record<string, Record<string, unknown>> = {}
        for (const row of rows) {
          const date = String(row.trade_date ?? '').slice(0, 10)
          map[`${date}:${String(row.session_type)}`] = row
        }
        setOverrides(map)
      })
      .catch(() => setOverrides({}))
  }, [sessionInstrument, view])

  const sessionFor = (date: string, type: 'DAY' | 'NIGHT') => {
    const base = sessions.find((row) => row.session_type === type)
      ?? defaultSessions.find((row) => row.session_type === type)!
    const override = overrides[`${date}:${type}`]
    return {
      enabled: override ? override.enabled !== false : true,
      start: override?.start_time ? String(override.start_time) : base.start_time,
      end: override?.end_time ? String(override.end_time) : base.end_time,
      overridden: Boolean(override),
    }
  }

  const openDay = (date: string) => {
    setDayEdit({
      date,
      rows: (['DAY', 'NIGHT'] as const).map((type) => {
        const session = sessionFor(date, type)
        return {
          type,
          enabled: session.enabled,
          start: session.start,
          end: session.end,
        }
      }),
    })
  }

  const saveDay = async () => {
    if (!sessionInstrument || !dayEdit) return
    setSessionBusy(true)
    setSessionMessage('')
    try {
      for (const row of dayEdit.rows) {
        await apiPut(
          `/api/v1/instruments/${encodeURIComponent(sessionInstrument)}/sessions/overrides`
          + `/${dayEdit.date}/${row.type}`,
          {
            enabled: row.enabled,
            startTime: row.start || null,
            endTime: row.end || null,
            reason: '交易日历按日编辑',
          })
      }
      setSessionMessage(`${dayEdit.date} 交易时段已保存`)
      setDayEdit(null)
      const from = view?.days[0]?.date
      const to = view?.days[view.days.length - 1]?.date
      if (from && to) {
        const rows = await apiGet<Array<Record<string, unknown>>>(
          `/api/v1/instruments/${encodeURIComponent(sessionInstrument)}/sessions/overrides`
          + `?from=${from}&to=${to}`)
        const map: Record<string, Record<string, unknown>> = {}
        for (const item of rows) {
          map[`${String(item.trade_date).slice(0, 10)}:${String(item.session_type)}`] = item
        }
        setOverrides(map)
      }
    } catch (ex) {
      setSessionMessage(ex instanceof Error ? ex.message : '按日时段保存失败')
    } finally {
      setSessionBusy(false)
    }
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
    apiGet<QuerySchedule>('/api/v1/query-schedule')
      .then(setQuerySchedule)
      .catch(() => undefined)
  }, [])

  const saveQuerySchedule = async () => {
    setSessionBusy(true)
    setSessionMessage('')
    try {
      const saved = await apiPut<QuerySchedule>('/api/v1/query-schedule', querySchedule)
      setQuerySchedule(saved)
      setSessionMessage('账户/持仓收盘查询时间已保存')
    } catch (ex) {
      setSessionMessage(ex instanceof Error ? ex.message : '收盘查询配置保存失败')
    } finally {
      setSessionBusy(false)
    }
  }

  useEffect(() => {
    apiGet<InstrumentOption[]>('/api/v1/instruments')
      .then((rows) => {
        const active = rows.filter((row) => row.active !== false)
          .sort((left, right) => left.id.localeCompare(right.id))
        setInstruments(active)
        setSessionInstrument((current) => current || active[0]?.id || '')
      })
      .catch(() => setInstruments([]))
  }, [])

  useEffect(() => {
    if (sessionInstrument) loadSessions(sessionInstrument)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sessionInstrument])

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
                标准商品期货：日盘 08:55-09:00 集合竞价、09:00-11:30（10:15-10:30 休息）、
                13:30-15:00；夜盘 20:55-21:00 集合竞价、21:00-02:30。
                日盘/夜盘外框可编辑，分钟级分段由系统统一执行；按日期取消夜盘需使用 session override。
              </Typography>
            </Box>
            <Stack direction="row" spacing={1}>
              <TextField select size="small" label="合约" value={sessionInstrument}
                onChange={(event) => setSessionInstrument(event.target.value)} sx={{ width: 190 }}>
                {instruments.map((instrument) => (
                  <MenuItem key={instrument.id} value={instrument.id}>
                    {instrument.id} · {instrument.exchange}
                  </MenuItem>
                ))}
              </TextField>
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
        <CardContent>
          <Typography variant="subtitle2">按日期覆盖</Typography>
          <Typography variant="caption" color="text.secondary">
            例如取消周五夜盘：选择周五、夜盘、关闭启用并保存；周五日盘不受影响。
          </Typography>
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5}
            alignItems={{ xs: 'stretch', md: 'center' }} sx={{ mt: 1.5 }} flexWrap="wrap" useFlexGap>
            <TextField size="small" type="date" label="日期" value={overrideDate}
              onChange={(event) => setOverrideDate(event.target.value)}
              InputLabelProps={{ shrink: true }} sx={{ width: 160 }} />
            <TextField select size="small" label="时段" value={overrideType}
              onChange={(event) => setOverrideType(event.target.value as 'DAY' | 'NIGHT')}
              sx={{ width: 120 }}>
              <MenuItem value="DAY">日盘</MenuItem>
              <MenuItem value="NIGHT">夜盘</MenuItem>
            </TextField>
            <FormControlLabel control={<Switch checked={overrideEnabled}
              onChange={(event) => setOverrideEnabled(event.target.checked)} />}
              label={overrideEnabled ? '启用' : '取消'} />
            <TextField size="small" type="time" label="开始覆盖" value={overrideStart}
              onChange={(event) => setOverrideStart(event.target.value)}
              InputLabelProps={{ shrink: true }} sx={{ width: 140 }} />
            <TextField size="small" type="time" label="结束覆盖" value={overrideEnd}
              onChange={(event) => setOverrideEnd(event.target.value)}
              InputLabelProps={{ shrink: true }} sx={{ width: 140 }} />
            <TextField size="small" label="原因" value={overrideReason}
              onChange={(event) => setOverrideReason(event.target.value)} sx={{ minWidth: 180 }} />
            <Button size="small" variant="contained" disabled={sessionBusy || !sessionInstrument}
              onClick={() => void saveOverride()}>保存覆盖</Button>
          </Stack>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2">收盘账户/持仓查询</Typography>
          <Typography variant="caption" color="text.secondary">
            CTP 适配器在日盘收盘和夜盘收盘各主动查询一次账户与持仓；修改后适配器热读取，无需重启。
          </Typography>
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5}
            alignItems={{ xs: 'stretch', md: 'center' }} sx={{ mt: 1.5 }} flexWrap="wrap" useFlexGap>
            <FormControlLabel control={<Switch checked={querySchedule.enabled}
              onChange={(event) => setQuerySchedule((current) => ({
                ...current, enabled: event.target.checked,
              }))} />} label={querySchedule.enabled ? '启用' : '停用'} />
            <TextField size="small" type="time" label="日盘收盘查询" value={querySchedule.dayClose}
              onChange={(event) => setQuerySchedule((current) => ({
                ...current, dayClose: event.target.value,
              }))} InputLabelProps={{ shrink: true }} sx={{ width: 170 }} />
            <TextField size="small" type="time" label="夜盘收盘查询" value={querySchedule.nightClose}
              onChange={(event) => setQuerySchedule((current) => ({
                ...current, nightClose: event.target.value,
              }))} InputLabelProps={{ shrink: true }} sx={{ width: 170 }} />
            <Button size="small" variant="contained" disabled={sessionBusy}
              onClick={() => void saveQuerySchedule()}>保存查询计划</Button>
          </Stack>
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
            {view?.days.map((day) => {
              const daySession = sessionFor(day.date, 'DAY')
              const nightSession = sessionFor(day.date, 'NIGHT')
              return (
                <Tooltip key={day.date} title={
                  `${day.date} · 点击编辑交易时段`
                  + (day.trading ? '' : day.weekend ? ' · 周末' : ' · 休市')
                }>
                  <Box
                    onClick={() => openDay(day.date)}
                    sx={{
                      minHeight: { xs: 72, md: 94 },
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
                      cursor: 'pointer',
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
                      <Stack spacing={0.15} sx={{ mt: 0.3 }}>
                        <Typography variant="caption" color="success.main"
                          sx={{ fontSize: 9, fontWeight: 600, whiteSpace: 'nowrap' }}>
                          日 {daySession.enabled ? `${daySession.start}-${daySession.end}` : '休'}
                        </Typography>
                        <Typography variant="caption"
                          color={nightSession.enabled ? 'text.secondary' : 'warning.main'}
                          sx={{ fontSize: 9, whiteSpace: 'nowrap' }}>
                          夜 {nightSession.enabled ? `${nightSession.start}-${nightSession.end}` : '休'}
                        </Typography>
                      </Stack>
                    ) : (
                      <Typography variant="caption" color={day.weekend ? 'text.disabled' : 'warning.main'}>
                        {day.weekend ? '周末' : '休市'}
                      </Typography>
                    )}
                  </Box>
                </Tooltip>
              )
            })}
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

      <Dialog open={Boolean(dayEdit)} onClose={() => !sessionBusy && setDayEdit(null)}
        fullWidth maxWidth="sm">
        <DialogTitle>{dayEdit?.date} · 编辑交易时段</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            合约 {sessionInstrument}。保存的是该日期的覆盖时段，不影响合约默认时段。
          </Typography>
          <Stack spacing={2}>
            {dayEdit?.rows.map((row, index) => (
              <Box key={row.type} sx={{ p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1.5 }}>
                <Stack direction="row" justifyContent="space-between" alignItems="center">
                  <Typography variant="subtitle2">{row.type === 'DAY' ? '日盘' : '夜盘'}</Typography>
                  <FormControlLabel
                    control={<Switch checked={row.enabled}
                      onChange={(event) => setDayEdit((current) => current ? {
                        ...current,
                        rows: current.rows.map((item, rowIndex) => rowIndex === index
                          ? { ...item, enabled: event.target.checked } : item),
                      } : current)} />}
                    label={row.enabled ? '启用' : '取消'} />
                </Stack>
                <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
                  <TextField size="small" type="time" label="开始" value={row.start}
                    disabled={!row.enabled}
                    onChange={(event) => setDayEdit((current) => current ? {
                      ...current,
                      rows: current.rows.map((item, rowIndex) => rowIndex === index
                        ? { ...item, start: event.target.value } : item),
                    } : current)}
                    InputLabelProps={{ shrink: true }} fullWidth />
                  <TextField size="small" type="time" label="结束" value={row.end}
                    disabled={!row.enabled}
                    onChange={(event) => setDayEdit((current) => current ? {
                      ...current,
                      rows: current.rows.map((item, rowIndex) => rowIndex === index
                        ? { ...item, end: event.target.value } : item),
                    } : current)}
                    InputLabelProps={{ shrink: true }} fullWidth />
                </Stack>
              </Box>
            ))}
          </Stack>
          {sessionMessage && <Alert severity={sessionMessage.includes('失败') ? 'error' : 'success'}
            sx={{ mt: 2 }}>{sessionMessage}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setDayEdit(null)} disabled={sessionBusy}>取消</Button>
          <Button variant="contained" onClick={() => void saveDay()} disabled={sessionBusy}>
            保存当天时段
          </Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
