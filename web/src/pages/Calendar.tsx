import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Divider,
  Stack,
  Typography,
} from '@mui/material'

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

type CalendarMonth = {
  year: number
  month: number
  days: CalendarDay[]
}

type UpcomingDay = { date: string; weekday: string }

const weekdays = ['一', '二', '三', '四', '五', '六', '日']

export default function Calendar() {
  const now = new Date()
  const [year, setYear] = useState(now.getFullYear())
  const [month, setMonth] = useState(now.getMonth() + 1)
  const [status, setStatus] = useState<CalendarStatus | null>(null)
  const [view, setView] = useState<CalendarMonth | null>(null)
  const [upcoming, setUpcoming] = useState<UpcomingDay[]>([])
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)

  useEffect(() => {
    let cancelled = false
    Promise.all([
      apiGet<CalendarStatus>('/api/v1/calendar/status'),
      apiGet<CalendarMonth>(`/api/v1/calendar/month?year=${year}&month=${month}`),
      apiGet<UpcomingDay[]>('/api/v1/calendar/upcoming?limit=10'),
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

  return (
    <Stack spacing={2} data-testid="calendar-page">
      <Box>
        <Typography variant="h5">交易日历</Typography>
        <Typography variant="caption" color="text.secondary">
          数据源与 quantlink-trading 共用：trading_days.txt（周一~周五 − 休市日）
        </Typography>
      </Box>

      {error && <Alert severity="error">{error}</Alert>}

      {status && !status.available && (
        <Alert severity="error">交易日历不可用：{status.error}</Alert>
      )}

      {status?.expired && (
        <Alert severity="error">交易日历已过期：最后一天 {status.lastDay}，请更新 trading_days.txt</Alert>
      )}

      {status && (
        <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.5 }}>
          {[
            ['今天', status.today],
            ['今日状态', status.todayTradingDay ? '交易日' : '非交易日'],
            ['下一交易日', status.nextTradingDay || '无'],
            ['距下一交易日', status.nextGapDays == null ? '—' : `${status.nextGapDays} 天`],
          ].map(([label, value]) => (
            <Card key={label} variant="outlined">
              <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                <Typography variant="caption" color="text.secondary">{label}</Typography>
                <Typography sx={{ fontSize: 20, fontWeight: 700 }}>{value}</Typography>
              </CardContent>
            </Card>
          ))}
        </Box>
      )}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Stack direction="row" spacing={1} alignItems="center">
              <Button size="small" onClick={() => shiftMonth(-1)}>上月</Button>
              <Typography variant="subtitle1">{year} 年 {month} 月</Typography>
              <Button size="small" onClick={() => shiftMonth(1)}>下月</Button>
            </Stack>
            <Stack direction="row" spacing={1}>
              <Chip size="small" color={status?.todayTradingDay ? 'success' : 'default'}
                label={status?.todayTradingDay ? '今天是交易日' : '今天休市'} />
              <Chip size="small" color={status?.nightSessionOk ? 'success' : 'warning'}
                label={status?.nightSessionOk ? '夜盘允许' : '夜盘取消'} />
              <Chip size="small" variant="outlined"
                label={`${status?.firstDay ?? '—'} ~ ${status?.lastDay ?? '—'} · ${status?.totalDays ?? 0} 天`} />
            </Stack>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(7, minmax(0, 1fr))', gap: 0.5 }}>
            {weekdays.map((day) => (
              <Typography key={day} variant="caption" align="center" color="text.secondary">{day}</Typography>
            ))}
            {blanks.map((i) => <Box key={`blank-${i}`} />)}
            {view?.days.map((day) => {
              const date = new Date(`${day.date}T00:00:00`)
              const color = day.trading ? 'success.main' : day.weekend ? 'text.disabled' : 'warning.main'
              const background = day.trading ? 'success.light' : day.weekend ? 'action.hover' : 'warning.light'
              return (
                <Box
                  key={day.date}
                  sx={{
                    minHeight: 54,
                    borderRadius: 1,
                    p: 0.75,
                    bgcolor: background,
                    border: day.today ? 2 : 1,
                    borderColor: day.today ? 'primary.main' : 'transparent',
                    opacity: day.past ? 0.55 : 1,
                  }}
                >
                  <Typography variant="caption" sx={{ color, fontWeight: day.today ? 700 : 500 }}>
                    {date.getDate()}
                  </Typography>
                  <Typography variant="caption" display="block" color="text.secondary">
                    {day.trading ? '交易' : day.weekend ? '周末' : '休市'}
                  </Typography>
                </Box>
              )
            })}
          </Box>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>接下来的交易日</Typography>
          <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
            {upcoming.map((day) => (
              <Chip key={day.date} label={`${day.date} · 周${weekdays[(new Date(`${day.date}T00:00:00`).getDay() + 6) % 7]}`} />
            ))}
            {upcoming.length === 0 && <Typography variant="body2" color="text.secondary">日历中没有后续交易日</Typography>}
          </Stack>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
            夜盘规则沿用 trading：今天是交易日且下一交易日距今 ≤ 3 自然日才允许夜盘。
          </Typography>
        </CardContent>
      </Card>
    </Stack>
  )
}
