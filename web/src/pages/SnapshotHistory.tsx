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
import RefreshIcon from '@mui/icons-material/Refresh'

type Run = {
  run_id: string
  trading_day: string
  session_type: string
  status: string
  issue_count: number
  cutoff_at: string | null
  started_at: string
  completed_at: string | null
  source: string
  issues_json?: string
}

type Item = {
  instrument_id: string
  exchange: string
  long_qty: number
  short_qty: number
  today_long: number
  today_short: number
  yesterday_long: number
  yesterday_short: number
  avg_price: number
}

type Snapshot = {
  snapshot_id: string
  scope_type: string
  scope_id: string
  account_id?: string
  strategy_version?: string | null
  deployment_id?: number | null
  total_long: number
  total_short: number
  status: string
  items: Item[]
}

type Detail = {
  run: Run
  snapshots: Snapshot[]
  dailyInit: Array<Record<string, unknown>>
}

function statusColor(status: string) {
  if (status === 'READY') return 'success'
  if (status === 'READY_WITH_UNASSIGNED' || status === 'READY_WITH_WARNINGS') return 'warning'
  if (status === 'MISMATCH' || status === 'FAILED') return 'error'
  return 'default'
}

export default function SnapshotHistory() {
  const [runs, setRuns] = useState<Run[]>([])
  const [detail, setDetail] = useState<Detail | null>(null)
  const [loading, setLoading] = useState(true)
  const [detailLoading, setDetailLoading] = useState(false)
  const [error, setError] = useState('')

  const reload = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      const rows = await apiGet<Run[]>('/api/v1/position-snapshots?limit=50')
      setRuns(rows)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载持仓快照失败')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void reload() }, [reload])

  const open = async (runId: string) => {
    setDetailLoading(true)
    setError('')
    try {
      setDetail(await apiGet<Detail>(
        `/api/v1/position-snapshots/${encodeURIComponent(runId)}`))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载快照详情失败')
    } finally {
      setDetailLoading(false)
    }
  }

  return (
    <Box>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 2 }}>
        <Box>
          <Typography variant="h5">收盘持仓快照</Typography>
          <Typography variant="body2" color="text.secondary">
            收盘后账户总持仓、策略持仓、手工/未分配和 daily_init 快照。
          </Typography>
        </Box>
        <Button size="small" startIcon={<RefreshIcon />} onClick={() => void reload()}>
          刷新
        </Button>
      </Stack>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {loading ? <PageSkeleton /> : (
        <Card variant="outlined" sx={{ mb: 2 }}>
          <CardContent sx={{ p: 0 }}>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>交易日</TableCell>
                  <TableCell>时段</TableCell>
                  <TableCell>状态</TableCell>
                  <TableCell align="right">问题</TableCell>
                  <TableCell>cutoff</TableCell>
                  <TableCell>来源</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {runs.map((run) => (
                  <TableRow key={run.run_id} hover>
                    <TableCell>{String(run.trading_day).slice(0, 10)}</TableCell>
                    <TableCell>{run.session_type}</TableCell>
                    <TableCell>
                      <Chip size="small" color={statusColor(run.status)} label={run.status} />
                    </TableCell>
                    <TableCell align="right">{run.issue_count}</TableCell>
                    <TableCell>{run.cutoff_at ?? '—'}</TableCell>
                    <TableCell>{run.source}</TableCell>
                    <TableCell align="right">
                      <Button size="small" onClick={() => void open(run.run_id)}>详情</Button>
                    </TableCell>
                  </TableRow>
                ))}
                {runs.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={7} align="center">
                      暂无快照
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      )}

      {detailLoading && <PageSkeleton />}
      {detail && <DetailView detail={detail} />}
    </Box>
  )
}

function DetailView({ detail }: { detail: Detail }) {
  const issues = detail.run.issues_json ?? '[]'
  return (
    <Stack spacing={2}>
      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={2} alignItems="center">
            <Typography variant="subtitle1">运行结果</Typography>
            <Chip size="small" color={statusColor(detail.run.status)} label={detail.run.status} />
            <Typography variant="caption" color="text.secondary">
              {detail.run.run_id}
            </Typography>
          </Stack>
          <Divider sx={{ my: 1 }} />
          <Typography variant="body2" component="pre" sx={{ whiteSpace: 'pre-wrap', m: 0 }}>
            {issues}
          </Typography>
        </CardContent>
      </Card>

      {detail.snapshots.map((snapshot) => (
        <Card variant="outlined" key={snapshot.snapshot_id}>
          <CardContent>
            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap">
              <Typography variant="subtitle2">{snapshot.scope_type}</Typography>
              <Typography variant="body2">{snapshot.scope_id}</Typography>
              <Chip size="small" label={`L ${snapshot.total_long} / S ${snapshot.total_short}`} />
              {snapshot.strategy_version && (
                <Chip size="small" variant="outlined" label={snapshot.strategy_version} />
              )}
              {snapshot.deployment_id != null && (
                <Chip size="small" variant="outlined" label={`deploy ${snapshot.deployment_id}`} />
              )}
            </Stack>
            <Table size="small" sx={{ mt: 1 }}>
              <TableHead>
                <TableRow>
                  <TableCell>合约</TableCell>
                  <TableCell>交易所</TableCell>
                  <TableCell align="right">多</TableCell>
                  <TableCell align="right">空</TableCell>
                  <TableCell align="right">今多</TableCell>
                  <TableCell align="right">今空</TableCell>
                  <TableCell align="right">昨多</TableCell>
                  <TableCell align="right">昨空</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {snapshot.items.map((item) => (
                  <TableRow key={`${snapshot.snapshot_id}-${item.instrument_id}`}>
                    <TableCell>{item.instrument_id}</TableCell>
                    <TableCell>{item.exchange}</TableCell>
                    <TableCell align="right">{item.long_qty}</TableCell>
                    <TableCell align="right">{item.short_qty}</TableCell>
                    <TableCell align="right">{item.today_long}</TableCell>
                    <TableCell align="right">{item.today_short}</TableCell>
                    <TableCell align="right">{item.yesterday_long}</TableCell>
                    <TableCell align="right">{item.yesterday_short}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      ))}

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>
            daily_init 快照（{detail.dailyInit.length}）
          </Typography>
          {detail.dailyInit.length === 0 ? (
            <Typography variant="body2" color="text.secondary">无 daily_init 快照</Typography>
          ) : detail.dailyInit.map((row) => (
            <Box key={String(row.snapshot_id)} sx={{ mb: 1 }}>
              <Stack direction="row" spacing={1} flexWrap="wrap">
                <Typography variant="body2">{String(row.strategy_id)}</Typography>
                <Chip size="small" variant="outlined"
                  label={String(row.strategy_version ?? '—')} />
                {row.deployment_id != null && (
                  <Chip size="small" variant="outlined"
                    label={`deploy ${row.deployment_id}`} />
                )}
              </Stack>
              <Typography variant="caption" color="text.secondary">
                avgPx={String(row.avg_px ?? '—')} ytd1={String(row.ytd1 ?? '—')}
                {' '}today1={String(row.today1 ?? '—')} ytd2={String(row.ytd2 ?? '—')}
              </Typography>
            </Box>
          ))}
        </CardContent>
      </Card>
    </Stack>
  )
}
