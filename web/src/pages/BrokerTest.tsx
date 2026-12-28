import { useCallback, useEffect, useState } from 'react'
import {
  Alert, Box, Button, Card, CardContent, Chip, FormControlLabel, Stack, Switch, Table, TableBody, TableCell,
  TableHead, TableRow, TextField, Typography,
} from '@mui/material'
import { apiGet, apiPut } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'
import { beep, setSoundEnabled, soundEnabled } from '../utils/beep'
import { formatDateTime } from '../utils/format'

type Rule = {
  metric: string
  threshold: number
  windowSeconds: number
  enabled: boolean
  count: number
  breached: boolean
  updatedAt: number
}

export type BrokerTestStatus = { enabled: boolean; accountId: string | null; rules: Rule[] }

type Warning = {
  id: number
  metric: string
  threshold: number
  windowSeconds: number
  firedCount: number
  peakCount: number
  firedAt: number
  resolvedAt?: number | null
}

type Draft = { threshold: string; windowSeconds: string; enabled: boolean }

const LABELS: Record<string, string> = {
  ORDER_COUNT: '报单笔数', CANCEL_COUNT: '撤单笔数', DUPLICATE_ORDER_COUNT: '重复报单笔数', TRADE_COUNT: '成交笔数',
}
const label = (metric: string) => LABELS[metric] ?? metric
const draftOf = (rule: Rule): Draft => ({
  threshold: String(rule.threshold), windowSeconds: String(rule.windowSeconds), enabled: rule.enabled,
})
const message = (ex: unknown) => (ex instanceof Error ? ex.message : String(ex))

/**
 * Order-frequency monitoring for the broker's acceptance test, on only while the control plane
 * names an account under test. Daily monitoring lives in 系统告警 and shares nothing with it.
 * The page reads once and on reconnect; the control plane pushes every change.
 */
export default function BrokerTest() {
  const [status, setStatus] = useState<BrokerTestStatus | null>(null)
  const [warnings, setWarnings] = useState<Warning[]>([])
  const [drafts, setDrafts] = useState<Record<string, Draft>>({})
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState<string | null>(null)
  const [sound, setSound] = useState(soundEnabled)

  const loadWarnings = useCallback(() => {
    apiGet<Warning[]>('/api/v1/broker-test/alerts').then(setWarnings).catch((ex) => setError(message(ex)))
  }, [])
  const load = useCallback(() => {
    apiGet<BrokerTestStatus>('/api/v1/broker-test')
      .then((next) => { setStatus(next); setError('') }).catch((ex) => setError(message(ex)))
    loadWarnings()
  }, [loadWarnings])
  useEffect(load, [load])
  useMarketEvent((payload) => {
    if (payload.type === 'market_connected') load()
    if (payload.type !== 'broker_test') return
    const next = payload as unknown as BrokerTestStatus & { fired: string[] }
    setStatus({ enabled: next.enabled, accountId: next.accountId, rules: next.rules })
    if (next.fired.length > 0) beep()
    loadWarnings()
  })

  const patch = (rule: Rule, change: Partial<Draft>) =>
    setDrafts((current) => ({ ...current, [rule.metric]: { ...draftOf(rule), ...current[rule.metric], ...change } }))

  const save = async (rule: Rule, draft: Draft) => {
    const threshold = Number(draft.threshold)
    const windowSeconds = Number(draft.windowSeconds)
    if (!Number.isInteger(threshold) || threshold < 1) { setError('阈值必须为不小于 1 的整数'); return }
    if (!Number.isInteger(windowSeconds) || windowSeconds < 1 || windowSeconds > 604800) {
      setError('时间窗必须为 1–604800 秒的整数')
      return
    }
    setBusy(rule.metric)
    try {
      setStatus(await apiPut<BrokerTestStatus>(`/api/v1/broker-test/rules/${encodeURIComponent(rule.metric)}`,
        { threshold, windowSeconds, enabled: draft.enabled }))
      setDrafts(({ [rule.metric]: _saved, ...rest }) => rest)
      setNotice(`${label(rule.metric)}阈值已保存`)
      setError('')
    } catch (ex) {
      setError(message(ex))
    } finally {
      setBusy(null)
    }
  }

  return (
    <Stack spacing={2} data-testid="broker-test-page">
      <Box>
        <Typography variant="h5">Broker 测试监控{status?.accountId ? ` · ${status.accountId}` : ''}</Typography>
        <Typography variant="caption" color="text.secondary">
          仅用于 broker 接入测试和测试报告：只统计测试账户的报单、撤单、重复报单、成交笔数，达到阈值时预警，不拦截下单。
          与日常系统告警无关。
        </Typography>
      </Box>
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {status && !status.enabled && (
        <Alert severity="info">未启用。测试时在控制面设置 QF_BROKER_TEST_ACCOUNT=测试账户 并重启控制面，测完去掉。</Alert>
      )}
      {status?.rules.filter((rule) => rule.breached).map((rule) => (
        <Alert key={rule.metric} severity="error" data-testid={`broker-test-warning-${rule.metric}`}>
          阈值预警 · {label(rule.metric)}：{rule.windowSeconds} 秒内 {rule.count} 笔 ≥ 阈值 {rule.threshold} 笔
        </Alert>
      ))}
      {status?.enabled && <>
        <Card variant="outlined">
          <CardContent>
            <FormControlLabel label="预警提示音" control={<Switch checked={sound}
              onChange={(event) => { setSound(event.target.checked); setSoundEnabled(event.target.checked) }} />} />
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>指标</TableCell><TableCell>启用</TableCell><TableCell>时间窗（秒）</TableCell>
                  <TableCell>阈值（笔）</TableCell><TableCell align="right">当前窗口笔数</TableCell>
                  <TableCell>状态</TableCell><TableCell>更新时间</TableCell><TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {status.rules.map((rule) => {
                  const draft = drafts[rule.metric] ?? draftOf(rule)
                  return (
                    <TableRow key={rule.metric} data-testid={`broker-test-rule-${rule.metric}`}>
                      <TableCell>{label(rule.metric)}</TableCell>
                      <TableCell>
                        <Switch size="small" checked={draft.enabled}
                          onChange={(event) => patch(rule, { enabled: event.target.checked })}
                          inputProps={{ 'aria-label': `${label(rule.metric)}启用` }} />
                      </TableCell>
                      <TableCell>
                        <TextField size="small" type="number" sx={{ width: 110 }} value={draft.windowSeconds}
                          onChange={(event) => patch(rule, { windowSeconds: event.target.value })}
                          inputProps={{ 'aria-label': `${label(rule.metric)}时间窗` }} />
                      </TableCell>
                      <TableCell>
                        <TextField size="small" type="number" sx={{ width: 100 }} value={draft.threshold}
                          onChange={(event) => patch(rule, { threshold: event.target.value })}
                          inputProps={{ 'aria-label': `${label(rule.metric)}阈值` }} />
                      </TableCell>
                      <TableCell align="right">{rule.count}</TableCell>
                      <TableCell>
                        <Chip size="small" color={rule.breached ? 'error' : 'success'} label={rule.breached ? '预警' : '正常'} />
                      </TableCell>
                      <TableCell>{formatDateTime(rule.updatedAt)}</TableCell>
                      <TableCell align="right">
                        <Button size="small" variant="contained" disabled={busy === rule.metric || !drafts[rule.metric]}
                          onClick={() => void save(rule, draft)}>保存</Button>
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1">预警记录（测试报告用）</Typography>
            <Table size="small" data-testid="broker-test-history">
              <TableHead>
                <TableRow>
                  <TableCell>触发时间</TableCell><TableCell>解除时间</TableCell><TableCell>指标</TableCell>
                  <TableCell align="right">时间窗（秒）</TableCell><TableCell align="right">阈值</TableCell>
                  <TableCell align="right">触发时笔数</TableCell><TableCell align="right">最高笔数</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {warnings.length === 0 && <TableRow><TableCell colSpan={7}>还没有预警</TableCell></TableRow>}
                {warnings.map((row) => (
                  <TableRow key={row.id}>
                    <TableCell>{formatDateTime(row.firedAt)}</TableCell>
                    <TableCell>{row.resolvedAt == null ? '预警中' : formatDateTime(row.resolvedAt)}</TableCell>
                    <TableCell>{label(row.metric)}</TableCell>
                    <TableCell align="right">{row.windowSeconds}</TableCell>
                    <TableCell align="right">{row.threshold}</TableCell>
                    <TableCell align="right">{row.firedCount}</TableCell>
                    <TableCell align="right">{row.peakCount}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      </>}
    </Stack>
  )
}
