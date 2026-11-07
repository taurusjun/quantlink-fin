import { useCallback, useEffect, useState } from 'react'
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
  endpoint: string
  agent_version: string
  status: string
  last_heartbeat: string | null
}

type Binding = {
  binding_id: number
  agent_id: string
  venue_id: string
  venue_name: string | null
  account_id: string
  account_name: string | null
  adapter_kind: string
  process_key: string
  status: string
  lease_epoch: number
  order_stream: number
  cancel_stream: number
  update_stream: number
  trade_stream: number
  md_stream: number | null
}

type Route = {
  route_id: string
  account_id: string
  venue_id: string
  binding_id: number
  agent_id: string
  fencing_token: number
  aeron_channel: string
  order_stream: number
  cancel_stream: number
  update_stream: number
  trade_stream: number
  status: string
}

type Deployment = {
  deployment_id: number
  strategy_id: string
  strategy_name: string | null
  strategy_version: string
  target_binding_id: number
  target_agent_id: string
  account_id: string
  generation: number
  desired_state: string
  actual_state: string
  status: string
  ack_at: string | null
  error: string
}

type Topology = {
  generatedAt: string
  phase: string
  agents: Agent[]
  bindings: Binding[]
  routes: Route[]
  deployments: Deployment[]
  invariants: {
    duplicateActiveLeases: number
    duplicateActiveOrderStreams: number
  }
}

function age(value: string | null) {
  if (!value) return '无心跳'
  const seconds = Math.max(0, Math.round((Date.now() - new Date(value).getTime()) / 1000))
  if (seconds < 60) return `${seconds}s 前`
  return `${Math.floor(seconds / 60)}m 前`
}

function statusColor(status: string): 'success' | 'warning' | 'error' | 'default' {
  if (['ONLINE', 'ACTIVE', 'RUNNING'].includes(status)) return 'success'
  if (['DEGRADED', 'PENDING', 'PUSHED', 'APPLYING', 'DRAINING'].includes(status)) return 'warning'
  if (['OFFLINE', 'FENCED', 'FAILED', 'REVOKED'].includes(status)) return 'error'
  return 'default'
}

export default function Execution() {
  const [data, setData] = useState<Topology | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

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

  if (loading && !data) return <PageSkeleton cards={6} />

  return (
    <Stack spacing={2} data-testid="execution-page">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={1.5}>
        <Box>
          <Typography variant="h5">执行管理</Typography>
          <Typography variant="caption" color="text.secondary">
            多 Runtime Agent · 柜台/账户绑定 · 路由诊断
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <Chip size="small" color="warning" variant="outlined" label="Phase 0 · 只读拓扑" />
          {data && <Chip size="small" variant="outlined" label={`刷新 ${new Date(data.generatedAt).toLocaleTimeString('zh-CN')}`} />}
          <Button size="small" variant="outlined" onClick={() => void load()}>刷新</Button>
        </Stack>
      </Stack>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Alert severity="info">
        当前页面只读展示执行所有权。订单路由仍使用 Phase 0 之前的全局流，Phase 1 才会按账户独立流切换。
      </Alert>

      {data && (
        <>
          <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.5 }}>
            {[
              ['Agents', String(data.agents.length)],
              ['Active Bindings', String(data.bindings.filter((b) => b.status === 'ACTIVE').length)],
              ['Active Routes', String(data.routes.filter((r) => r.status === 'ACTIVE').length)],
              ['Deployments', String(data.deployments.length)],
            ].map(([label, value]) => (
              <Card key={label} variant="outlined">
                <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                  <Typography variant="caption" color="text.secondary">{label}</Typography>
                  <Typography sx={{ fontSize: 24, fontWeight: 700 }}>{value}</Typography>
                </CardContent>
              </Card>
            ))}
          </Box>

          {(data.invariants.duplicateActiveLeases > 0 || data.invariants.duplicateActiveOrderStreams > 0) && (
            <Alert severity="error">
              检测到执行所有权冲突：重复租约 {data.invariants.duplicateActiveLeases}，
              重复订单流 {data.invariants.duplicateActiveOrderStreams}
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
                    <TableCell>Endpoint</TableCell>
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
                      <TableCell>{agent.endpoint || '—'}</TableCell>
                    </TableRow>
                  ))}
                  {data.agents.length === 0 && (
                    <TableRow><TableCell colSpan={6} align="center">暂无 Agent</TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>柜台 / Agent / 账户绑定</Typography>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>柜台</TableCell>
                    <TableCell>账户</TableCell>
                    <TableCell>Agent</TableCell>
                    <TableCell>Adapter</TableCell>
                    <TableCell>状态</TableCell>
                    <TableCell>Lease</TableCell>
                    <TableCell>Order / Cancel</TableCell>
                    <TableCell>Update / Trade</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.bindings.map((binding) => (
                    <TableRow key={binding.binding_id} hover>
                      <TableCell>{binding.venue_name ?? binding.venue_id}</TableCell>
                      <TableCell>{binding.account_id} · {binding.account_name ?? '—'}</TableCell>
                      <TableCell>{binding.agent_id}</TableCell>
                      <TableCell>{binding.adapter_kind} · {binding.process_key}</TableCell>
                      <TableCell><Chip size="small" color={statusColor(binding.status)} label={binding.status} /></TableCell>
                      <TableCell>epoch {binding.lease_epoch}</TableCell>
                      <TableCell>{binding.order_stream} / {binding.cancel_stream}</TableCell>
                      <TableCell>{binding.update_stream} / {binding.trade_stream}</TableCell>
                    </TableRow>
                  ))}
                  {data.bindings.length === 0 && (
                    <TableRow><TableCell colSpan={8} align="center">暂无绑定</TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', xl: '1fr 1fr' }, gap: 2 }}>
            <Card variant="outlined">
              <CardContent>
                <Typography variant="subtitle2" sx={{ mb: 1 }}>订单路由</Typography>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>Route</TableCell>
                      <TableCell>账户</TableCell>
                      <TableCell>流</TableCell>
                      <TableCell>状态</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {data.routes.map((route) => (
                      <TableRow key={route.route_id} hover>
                        <TableCell>{route.route_id}</TableCell>
                        <TableCell>{route.account_id}</TableCell>
                        <TableCell>{route.order_stream} / {route.cancel_stream}</TableCell>
                        <TableCell><Chip size="small" color={statusColor(route.status)} label={route.status} /></TableCell>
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
                      <TableCell>Agent</TableCell>
                      <TableCell>desired / actual</TableCell>
                      <TableCell>状态</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {data.deployments.map((deployment) => (
                      <TableRow key={deployment.deployment_id} hover>
                        <TableCell>{deployment.strategy_id} · {deployment.strategy_version} · gen {deployment.generation}</TableCell>
                        <TableCell>{deployment.target_agent_id}</TableCell>
                        <TableCell>{deployment.desired_state} / {deployment.actual_state}</TableCell>
                        <TableCell><Chip size="small" color={statusColor(deployment.status)} label={deployment.status} /></TableCell>
                      </TableRow>
                    ))}
                    {data.deployments.length === 0 && (
                      <TableRow><TableCell colSpan={4} align="center">暂无部署记录</TableCell></TableRow>
                    )}
                  </TableBody>
                </Table>
              </CardContent>
            </Card>
          </Box>

          <Divider />
          <Typography variant="caption" color="text.secondary">
            Phase 0 只读：不改变手工单、策略单、撤单的现有路由。
          </Typography>
        </>
      )}
    </Stack>
  )
}
