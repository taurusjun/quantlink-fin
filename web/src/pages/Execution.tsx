import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Stack,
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
  fencing_token: number
  order_stream: number
  cancel_stream: number
  update_stream: number
  trade_stream: number
  md_stream: number | null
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
  deployments: Deployment[]
  invariants: {
    duplicateActiveAccounts: number
    duplicateActiveAgents: number
    duplicateActiveOrderStreams: number
  }
}

function statusColor(status: string): 'success' | 'warning' | 'error' | 'default' {
  if (['ONLINE', 'ACTIVE', 'RUNNING'].includes(status)) return 'success'
  if (['DEGRADED', 'PENDING', 'PUSHED', 'APPLYING', 'DRAINING'].includes(status)) return 'warning'
  if (['OFFLINE', 'FENCED', 'FAILED', 'REVOKED', 'RELEASED'].includes(status)) return 'error'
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

  const act = async (orsId: string, action: 'activate' | 'drain' | 'release') => {
    setError('')
    try {
      await apiPost(`/api/v1/execution/ors/${orsId}/${action}`, {})
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'ORS 操作失败')
    }
  }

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

  if (loading && !data) return <PageSkeleton cards={4} />

  const activeOrs = data?.orsInstances.filter((ors) => ors.status === 'ACTIVE').length ?? 0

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
              ['ACTIVE ORS', String(activeOrs)],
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
                    <TableCell align="right">Fencing</TableCell>
                    <TableCell>Order / Cancel</TableCell>
                    <TableCell>Update / Trade</TableCell>
                    <TableCell align="right">操作</TableCell>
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
                      <TableCell align="right">{ors.fencing_token}</TableCell>
                      <TableCell>{ors.order_stream} / {ors.cancel_stream}</TableCell>
                      <TableCell>{ors.update_stream} / {ors.trade_stream}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {ors.status !== 'ACTIVE' && (
                          <Button size="small" color="success" onClick={() => void act(ors.ors_id, 'activate')}>激活</Button>
                        )}
                        {ors.status === 'ACTIVE' && (
                          <Button size="small" color="warning" onClick={() => void act(ors.ors_id, 'drain')}>Drain</Button>
                        )}
                        {ors.status !== 'RELEASED' && (
                          <Button size="small" color="error" onClick={() => void act(ors.ors_id, 'release')}>释放</Button>
                        )}
                      </TableCell>
                    </TableRow>
                  ))}
                  {data.orsInstances.length === 0 && (
                    <TableRow><TableCell colSpan={10} align="center">暂无 ORS 实例</TableCell></TableRow>
                  )}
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
                    </TableRow>
                  ))}
                  {data.deployments.length === 0 && (
                    <TableRow><TableCell colSpan={5} align="center">暂无部署记录</TableCell></TableRow>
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
