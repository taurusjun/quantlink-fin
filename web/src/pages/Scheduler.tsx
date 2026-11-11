import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost, apiPut } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import { useConfirm } from '../components/ConfirmDialog'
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
  Drawer,
  IconButton,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import RefreshIcon from '@mui/icons-material/Refresh'
import PlayArrowIcon from '@mui/icons-material/PlayArrow'
import HistoryIcon from '@mui/icons-material/History'
import EditIcon from '@mui/icons-material/Edit'

type Job = {
  jobKey: string
  name: string
  jobType: 'INTERNAL' | 'AGENT' | 'SYSTEMD_READONLY'
  schedule: string
  timezone: string
  enabled: boolean
  tradingDayOnly: boolean
  nextRunAt: string | null
  lastRunAt: string | null
  lastStatus: string
  lastError: string
}

type Run = {
  run_id: number
  trigger_type: string
  started_at: string
  finished_at: string | null
  status: string
  message: string
  requested_by: string
}

const TYPE_LABEL: Record<string, string> = {
  INTERNAL: '内部任务',
  AGENT: 'Agent 会话',
  SYSTEMD_READONLY: 'systemd 只读',
}

function statusColor(status: string): 'success' | 'warning' | 'error' | 'default' {
  if (status === 'SUCCESS') return 'success'
  if (status === 'RUNNING') return 'warning'
  if (status === 'FAILED') return 'error'
  return 'default'
}

function when(value: string | null) {
  if (!value) return '—'
  return new Date(value).toLocaleString('zh-CN')
}

export default function Scheduler() {
  const confirm = useConfirm()
  const [jobs, setJobs] = useState<Job[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [edit, setEdit] = useState<Job | null>(null)
  const [schedule, setSchedule] = useState('')
  const [enabled, setEnabled] = useState(true)
  const [runs, setRuns] = useState<Run[]>([])
  const [runsFor, setRunsFor] = useState<Job | null>(null)
  const [busy, setBusy] = useState('')

  const load = useCallback(async () => {
    try {
      const data = await apiGet<Job[]>('/api/v1/scheduled-jobs')
      setJobs(data)
      setError('')
      setLoading(false)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '调度任务加载失败')
      setLoading(false)
    }
  }, [])

  useEffect(() => { void load() }, [load])

  const save = async () => {
    if (!edit) return
    setBusy(edit.jobKey)
    try {
      const updated = await apiPut<Job>(`/api/v1/scheduled-jobs/${edit.jobKey}`, {
        schedule,
        enabled,
      })
      setJobs((current) => current.map((job) => job.jobKey === updated.jobKey ? updated : job))
      setEdit(null)
      setNotice(`已保存 ${edit.name}`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存失败')
    } finally {
      setBusy('')
    }
  }

  const run = async (job: Job) => {
    if (!(await confirm({
      title: '立即执行任务',
      message: `立即执行「${job.name}」？`,
      confirmLabel: '执行',
    }))) return
    setBusy(job.jobKey)
    try {
      const result = await apiPost<{ status: string; runId?: number }>(
        `/api/v1/scheduled-jobs/${job.jobKey}/run`, {})
      setNotice(`${job.name}: ${result.status}${result.runId ? ` #${result.runId}` : ''}`)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '执行失败')
    } finally {
      setBusy('')
    }
  }

  const history = async (job: Job) => {
    setRunsFor(job)
    setRuns([])
    try {
      setRuns(await apiGet<Run[]>(`/api/v1/scheduled-jobs/${job.jobKey}/runs?limit=50`))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '执行历史加载失败')
    }
  }

  if (loading) return <PageSkeleton cards={4} />

  const internal = jobs.filter((job) => job.jobType === 'INTERNAL').length
  const failed = jobs.filter((job) => job.lastStatus === 'FAILED').length

  return (
    <Stack spacing={2}>
      <Stack direction="row" alignItems="center" justifyContent="space-between">
        <Box>
          <Typography variant="h5">统一任务调度</Typography>
          <Typography variant="body2" color="text.secondary">
            内部任务由 control-plane 执行；Agent/systemd 任务只读展示，避免在错误边界另开会话。
          </Typography>
        </Box>
        <Button startIcon={<RefreshIcon />} onClick={() => void load()}>刷新</Button>
      </Stack>

      {error && <Alert severity="error">{error}</Alert>}
      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}

      <Stack direction="row" spacing={1}>
        <Chip label={`任务 ${jobs.length}`} />
        <Chip label={`内部 ${internal}`} color="primary" variant="outlined" />
        <Chip label={`失败 ${failed}`} color={failed ? 'error' : 'default'} variant="outlined" />
      </Stack>

      <Card>
        <CardContent sx={{ p: 0 }}>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>任务</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>计划</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>上次</TableCell>
                <TableCell>下次</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {jobs.map((job) => (
                <TableRow key={job.jobKey} hover>
                  <TableCell>
                    <Typography variant="body2">{job.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{job.jobKey}</Typography>
                  </TableCell>
                  <TableCell>
                    <Chip size="small" label={TYPE_LABEL[job.jobType] ?? job.jobType}
                      color={job.jobType === 'INTERNAL' ? 'primary' : 'default'} variant="outlined" />
                  </TableCell>
                  <TableCell>
                    <Typography variant="body2" sx={{ fontFamily: 'monospace' }}>{job.schedule}</Typography>
                    {job.tradingDayOnly && <Typography variant="caption" color="text.secondary">仅交易日</Typography>}
                  </TableCell>
                  <TableCell>
                    <Chip size="small" label={job.lastStatus}
                      color={statusColor(job.lastStatus)} />
                    {job.lastError && <Typography variant="caption" color="error" display="block">{job.lastError}</Typography>}
                  </TableCell>
                  <TableCell>{when(job.lastRunAt)}</TableCell>
                  <TableCell>{when(job.nextRunAt)}</TableCell>
                  <TableCell align="right">
                    <IconButton size="small" title="执行历史" onClick={() => void history(job)}>
                      <HistoryIcon fontSize="small" />
                    </IconButton>
                    <IconButton size="small" title="编辑计划"
                      onClick={() => { setEdit(job); setSchedule(job.schedule); setEnabled(job.enabled) }}>
                      <EditIcon fontSize="small" />
                    </IconButton>
                    <IconButton size="small" title="立即执行"
                      disabled={busy === job.jobKey || job.jobType !== 'INTERNAL'}
                      onClick={() => void run(job)}>
                      <PlayArrowIcon fontSize="small" />
                    </IconButton>
                  </TableCell>
                </TableRow>
              ))}
              {!jobs.length && <TableRow><TableCell colSpan={7}>暂无任务</TableCell></TableRow>}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Dialog open={Boolean(edit)} onClose={() => setEdit(null)} fullWidth maxWidth="sm">
        <DialogTitle>编辑任务计划</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Typography variant="body2" color="text.secondary">{edit?.name} · {edit?.jobKey}</Typography>
            <TextField label="计划（cron 或 HH:mm[,HH:mm]）" value={schedule}
              onChange={(event) => setSchedule(event.target.value)} fullWidth />
            <TextField select label="启用" value={enabled ? 'true' : 'false'}
              onChange={(event) => setEnabled(event.target.value === 'true')}>
              <option value="true">启用</option>
              <option value="false">停用</option>
            </TextField>
            <Alert severity="info">
              内部任务可由本页立即执行；AGENT/systemd 任务只读，实际执行仍在 Agent 会话或 systemd。
            </Alert>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setEdit(null)}>取消</Button>
          <Button variant="contained" disabled={busy === edit?.jobKey} onClick={() => void save()}>保存</Button>
        </DialogActions>
      </Dialog>

      <Drawer anchor="right" open={Boolean(runsFor)} onClose={() => setRunsFor(null)}>
        <Box sx={{ width: 560, p: 2 }}>
          <Typography variant="h6">执行历史 · {runsFor?.name}</Typography>
          <Table size="small" sx={{ mt: 2 }}>
            <TableHead>
              <TableRow>
                <TableCell>开始</TableCell><TableCell>触发</TableCell>
                <TableCell>状态</TableCell><TableCell>执行人</TableCell><TableCell>信息</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {runs.map((run) => (
                <TableRow key={run.run_id}>
                  <TableCell>{when(run.started_at)}</TableCell>
                  <TableCell>{run.trigger_type}</TableCell>
                  <TableCell><Chip size="small" label={run.status} color={statusColor(run.status)} /></TableCell>
                  <TableCell>{run.requested_by || '—'}</TableCell>
                  <TableCell>{run.message || '—'}</TableCell>
                </TableRow>
              ))}
              {!runs.length && <TableRow><TableCell colSpan={5}>暂无执行记录</TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      </Drawer>
    </Stack>
  )
}
