import { useCallback, useEffect, useState } from 'react'
import { apiDelete, apiGet, apiPost } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  MenuItem,
  Stack,
  TextField,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material'

type Agent = {
  agent_id: string
  display_name: string
  hostname: string
  agent_version: string
  status: string
  last_heartbeat: string | null
}

type OrsInstance = {
  ors_id: string
  agent_id: string
  venue_id: string
  venue_name: string | null
  account_id: string
  account_name: string | null
  adapter_kind: string
  process_key: string
  status: string
  pid: number
  started_at: string | null
  error: string
  fencing_token: number
  order_stream: number
  cancel_stream: number
  update_stream: number
  trade_stream: number
  md_stream: number | null
  last_heartbeat: string | null
}

type StrategyBinding = {
  binding_id: number
  agent_id: string
  ors_id: string
  strategy_id: string
  strategy_name: string | null
  strategy_version: string
  status: string
}

type RuntimeInstance = {
  instance_id: string
  strategy_id: string
  actual_version: string
  status: string
  pid: number
  last_heartbeat: string | null
}

type StrategyAlert = {
  alert_id: number
  strategy_id: string
  account_id: string
  instrument_id: string
  side: string
  price: number
  qty: number
  reason: string
  status: string
  created_at: string
}

type Deployment = {
  deployment_id: number
  strategy_id: string
  strategy_name: string | null
  strategy_version: string
  target_ors_id: string | null
  target_agent_id: string
  account_id: string
  generation: number
  desired_state: string
  actual_state: string
  status: string
}

type Topology = {
  generatedAt: string
  phase: string
  agents: Agent[]
  orsInstances: OrsInstance[]
  strategyBindings: StrategyBinding[]
  runtimeInstances: RuntimeInstance[]
  deployments: Deployment[]
  invariants: {
    duplicateActiveAccounts: number
    duplicateActiveAgents: number
    duplicateActiveOrderStreams: number
  }
}

function statusColor(status: string): 'success' | 'warning' | 'error' | 'default' {
  if (['ONLINE', 'ACTIVE', 'RUNNING'].includes(status)) return 'success'
  if (['DEGRADED', 'INACTIVE', 'PENDING', 'PUSHED', 'APPLYING', 'DRAINING'].includes(status)) return 'warning'
  if (['OFFLINE', 'FENCED', 'FAILED', 'REVOKED', 'RELEASED', 'HALTED', 'ERROR'].includes(status)) return 'error'
  return 'default'
}

function age(value: string | null) {
  if (!value) return '无心跳'
  const seconds = Math.max(0, Math.round((Date.now() - new Date(value).getTime()) / 1000))
  return seconds < 60 ? `${seconds}s 前` : `${Math.floor(seconds / 60)}m 前`
}

export default function Execution() {
  const [data, setData] = useState<Topology | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [strategies, setStrategies] = useState<Array<{ id: string; name: string; version: string }>>([])
  const [bindAgent, setBindAgent] = useState('')
  const [bindStrategy, setBindStrategy] = useState('')
  const [bindError, setBindError] = useState('')
  const [alerts, setAlerts] = useState<StrategyAlert[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setData(await apiGet<Topology>('/api/v1/execution/topology'))
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载执行拓扑失败')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void load() }, [load])

  const loadAlerts = useCallback(async () => {
    try {
      setAlerts(await apiGet<StrategyAlert[]>('/api/v1/strategy/alerts?status=NEW&limit=20'))
    } catch {
      setAlerts([])
    }
  }, [])

  useEffect(() => {
    void loadAlerts()
    const timer = window.setInterval(() => { void loadAlerts() }, 5000)
    return () => window.clearInterval(timer)
  }, [loadAlerts])

  useEffect(() => {
    void apiGet<Array<{ id: string; name: string; version: string }>>('/api/v1/strategies')
      .then(setStrategies)
      .catch(() => setStrategies([]))
  }, [])

  const bind = async () => {
    setBindError('')
    const ors = data?.orsInstances.find((item) => item.agent_id === bindAgent)
    if (!bindAgent || !bindStrategy || !ors) {
      setBindError('请选择 Agent 和策略，且该 Agent 必须有 ORS')
      return
    }
    try {
      await apiPost(`/api/v1/agents/${bindAgent}/strategies`, {
        strategyId: bindStrategy,
        version: strategies.find((item) => item.id === bindStrategy)?.version ?? 'v0.1.0',
        orsId: ors.ors_id,
      })
      await load()
    } catch (ex) {
      setBindError(ex instanceof Error ? ex.message : '绑定失败')
    }
  }

  const ackAlert = async (id: number) => {
    try {
      await apiPost(`/api/v1/strategy/alerts/${id}/ack`, {})
      await loadAlerts()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '确认提醒失败')
    }
  }

  const activateDeployment = async (id: number) => {
    setError('')
    try {
      await apiPost(`/api/v1/strategy-deployments/${id}/activate`, {})
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '激活部署失败')
    }
  }

  const deactivateDeployment = async (id: number) => {
    setError('')
    try {
      await apiPost(`/api/v1/strategy-deployments/${id}/deactivate`, {})
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '停止部署失败')
    }
  }

  const unbind = async (agentId: string, strategyId: string) => {
    setBindError('')
    try {
      await apiDelete(`/api/v1/agents/${agentId}/strategies/${strategyId}`)
      await load()
    } catch (ex) {
      setBindError(ex instanceof Error ? ex.message : '解绑失败')
    }
  }

  if (loading && !data) return <PageSkeleton cards={4} />

  const runningOrs = data?.orsInstances.filter((ors) => ors.status === 'RUNNING').length ?? 0

  return (
    <Stack spacing={2} data-testid="execution-page">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={1.5}>
        <Box>
          <Typography variant="h5">执行管理</Typography>
          <Typography variant="caption" color="text.secondary">
            1 ORS = 1 柜台 = 1 账户 · 策略与 ORS 同机
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <Chip size="small" color="warning" variant="outlined" label="ORS 简化模型" />
          {data && <Chip size="small" variant="outlined" label={`刷新 ${new Date(data.generatedAt).toLocaleTimeString('zh-CN')}`} />}
          <Button size="small" variant="outlined" onClick={() => void load()}>刷新</Button>
        </Stack>
      </Stack>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Alert severity="info">
        当前执行模型：一个 Runtime Agent 只托管一个 ORS；一个 ORS 只绑定一个柜台和一个账户；SimLocal 作为进程内 ORS。
      </Alert>

      {data && (
        <>
          <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.5 }}>
            {[
              ['Agents', String(data.agents.length)],
              ['ORS 实例', String(data.orsInstances.length)],
              ['RUNNING ORS', String(runningOrs)],
              ['策略部署', String(data.deployments.length)],
            ].map(([label, value]) => (
              <Card key={label} variant="outlined">
                <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                  <Typography variant="caption" color="text.secondary">{label}</Typography>
                  <Typography sx={{ fontSize: 24, fontWeight: 700 }}>{value}</Typography>
                </CardContent>
              </Card>
            ))}
          </Box>

          {(data.invariants.duplicateActiveAccounts > 0
            || data.invariants.duplicateActiveAgents > 0
            || data.invariants.duplicateActiveOrderStreams > 0) && (
            <Alert severity="error">
              执行所有权冲突：账户 {data.invariants.duplicateActiveAccounts}，
              Agent {data.invariants.duplicateActiveAgents}，
              重复流 {data.invariants.duplicateActiveOrderStreams}
            </Alert>
          )}

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>Runtime Agents</Typography>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>Agent</TableCell>
                    <TableCell>主机</TableCell>
                    <TableCell>版本</TableCell>
                    <TableCell>状态</TableCell>
                    <TableCell>心跳</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.agents.map((agent) => (
                    <TableRow key={agent.agent_id} hover>
                      <TableCell sx={{ fontWeight: 600 }}>{agent.agent_id}</TableCell>
                      <TableCell>{agent.hostname}</TableCell>
                      <TableCell>{agent.agent_version}</TableCell>
                      <TableCell><Chip size="small" color={statusColor(agent.status)} label={agent.status} /></TableCell>
                      <TableCell>{age(agent.last_heartbeat)}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>ORS 实例</Typography>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>ORS</TableCell>
                    <TableCell>柜台</TableCell>
                    <TableCell>账户</TableCell>
                    <TableCell>Agent</TableCell>
                    <TableCell>Adapter</TableCell>
                    <TableCell>状态</TableCell>
                    <TableCell>PID</TableCell>
                    <TableCell>心跳</TableCell>
                    <TableCell align="right">Fencing</TableCell>
                    <TableCell>Order / Cancel</TableCell>
                    <TableCell>Update / Trade</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.orsInstances.map((ors) => (
                    <TableRow key={ors.ors_id} hover>
                      <TableCell sx={{ fontWeight: 600 }}>{ors.ors_id}</TableCell>
                      <TableCell>{ors.venue_name ?? ors.venue_id}</TableCell>
                      <TableCell>{ors.account_id} · {ors.account_name ?? '—'}</TableCell>
                      <TableCell>{ors.agent_id}</TableCell>
                      <TableCell>{ors.adapter_kind} · {ors.process_key}</TableCell>
                      <TableCell><Chip size="small" color={statusColor(ors.status)} label={ors.status} /></TableCell>
                      <TableCell>{ors.pid || '—'}</TableCell>
                      <TableCell>{age(ors.last_heartbeat)}</TableCell>
                      <TableCell align="right">{ors.fencing_token}</TableCell>
                      <TableCell>{ors.order_stream} / {ors.cancel_stream}</TableCell>
                      <TableCell>{ors.update_stream} / {ors.trade_stream}</TableCell>
                    </TableRow>
                  ))}
                  {data.orsInstances.length === 0 && (
                    <TableRow><TableCell colSpan={11} align="center">暂无 ORS 实例</TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>RuntimeAgent 策略绑定</Typography>
              <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems={{ md: 'center' }} sx={{ mb: 1.5 }}>
                <TextField size="small" select label="Agent" value={bindAgent}
                  onChange={(event) => setBindAgent(event.target.value)} sx={{ minWidth: 200 }}>
                  {data.agents.map((agent) => (
                    <MenuItem key={agent.agent_id} value={agent.agent_id}>{agent.agent_id}</MenuItem>
                  ))}
                </TextField>
                <TextField size="small" select label="策略" value={bindStrategy}
                  onChange={(event) => setBindStrategy(event.target.value)} sx={{ minWidth: 220 }}>
                  {strategies.map((strategy) => (
                    <MenuItem key={strategy.id} value={strategy.id}>{strategy.id} · {strategy.name}</MenuItem>
                  ))}
                </TextField>
                <Button size="small" variant="contained" onClick={() => void bind()}>绑定策略</Button>
                {bindError && <Typography variant="caption" color="error.main">{bindError}</Typography>}
              </Stack>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>Agent</TableCell>
                    <TableCell>ORS</TableCell>
                    <TableCell>策略</TableCell>
                    <TableCell>版本</TableCell>
                    <TableCell>进程</TableCell>
                    <TableCell>状态</TableCell>
                    <TableCell align="right">操作</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.strategyBindings.map((binding) => (
                    <TableRow key={binding.binding_id} hover>
                      <TableCell>{binding.agent_id}</TableCell>
                      <TableCell>{binding.ors_id}</TableCell>
                      <TableCell>{binding.strategy_id} · {binding.strategy_name ?? '—'}</TableCell>
                      <TableCell>{binding.strategy_version}</TableCell>
                      <TableCell>
                        {(() => {
                          const candidates = data.runtimeInstances.filter((item) =>
                            item.strategy_id === binding.strategy_id)
                          const instance = candidates.find((item) => item.status === 'UP')
                            ?? candidates[0]
                          if (!instance) return <Typography variant="caption" color="text.secondary">未启动</Typography>
                          return (
                            <Stack direction="row" spacing={0.5} alignItems="center">
                              <Chip size="small" color={statusColor(instance.status)} label={instance.status} />
                              <Typography variant="caption" color="text.secondary">
                                pid {instance.pid} · {age(instance.last_heartbeat)}
                              </Typography>
                            </Stack>
                          )
                        })()}
                      </TableCell>
                      <TableCell><Chip size="small" color={statusColor(binding.status)} label={binding.status} /></TableCell>
                      <TableCell align="right">
                        <Button size="small" color="error"
                          onClick={() => void unbind(binding.agent_id, binding.strategy_id)}>解绑</Button>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>策略部署</Typography>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>策略</TableCell>
                    <TableCell>目标 ORS</TableCell>
                    <TableCell>账户</TableCell>
                    <TableCell>desired / actual</TableCell>
                    <TableCell>状态</TableCell>
                    <TableCell align="right">操作</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.deployments.map((deployment) => (
                    <TableRow key={deployment.deployment_id} hover>
                      <TableCell>
                        {deployment.strategy_id} · {deployment.strategy_version} · gen {deployment.generation}
                      </TableCell>
                      <TableCell>{deployment.target_ors_id ?? '—'}</TableCell>
                      <TableCell>{deployment.account_id}</TableCell>
                      <TableCell>{deployment.desired_state} / {deployment.actual_state}</TableCell>
                      <TableCell><Chip size="small" color={statusColor(deployment.status)} label={deployment.status} /></TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {deployment.status === 'ACTIVE' ? (
                          <Button size="small" color="warning"
                            onClick={() => void deactivateDeployment(deployment.deployment_id)}>停止</Button>
                        ) : (
                          <Button size="small" color="success"
                            onClick={() => void activateDeployment(deployment.deployment_id)}>激活</Button>
                        )}
                      </TableCell>
                    </TableRow>
                  ))}
                  {data.deployments.length === 0 && (
                    <TableRow><TableCell colSpan={6} align="center">暂无部署记录</TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
                <Typography variant="subtitle2">策略提醒（INACTIVE 触发）</Typography>
                <Chip size="small" color={alerts.length ? 'warning' : 'default'} label={`${alerts.length} NEW`} />
              </Stack>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>策略</TableCell>
                    <TableCell>合约</TableCell>
                    <TableCell>方向</TableCell>
                    <TableCell align="right">价格</TableCell>
                    <TableCell align="right">数量</TableCell>
                    <TableCell>原因</TableCell>
                    <TableCell>时间</TableCell>
                    <TableCell align="right">操作</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {alerts.map((alert) => (
                    <TableRow key={alert.alert_id} hover>
                      <TableCell>{alert.strategy_id}</TableCell>
                      <TableCell>{alert.instrument_id}</TableCell>
                      <TableCell>{alert.side}</TableCell>
                      <TableCell align="right">{alert.price.toFixed(2)}</TableCell>
                      <TableCell align="right">{alert.qty}</TableCell>
                      <TableCell>{alert.reason}</TableCell>
                      <TableCell>{new Date(alert.created_at).toLocaleTimeString('zh-CN')}</TableCell>
                      <TableCell align="right">
                        <Button size="small" onClick={() => void ackAlert(alert.alert_id)}>确认</Button>
                      </TableCell>
                    </TableRow>
                  ))}
                  {alerts.length === 0 && (
                    <TableRow><TableCell colSpan={8} align="center">暂无提醒</TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </CardContent>
          </Card>
        </>
      )}
    </Stack>
  )
}
