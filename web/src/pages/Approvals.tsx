import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import { useConfirm } from '../components/ConfirmDialog'
import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions,
  DialogContent, DialogTitle, Stack, Table, TableBody, TableCell, TableHead,
  TableRow, TextField, Typography } from '@mui/material'

type Approval = {
  approval_id: number
  action: string
  target: string
  status: string
  requested_by: string
  approved_by: string
  created_at: string
  approved_at: string | null
  payload_json?: string
}

export default function Approvals() {
  const confirm = useConfirm()
  const [rows, setRows] = useState<Approval[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [action, setAction] = useState('DEPLOY_ACTIVATE')
  const [target, setTarget] = useState('')
  const [beforeJson, setBeforeJson] = useState('{}')
  const [afterJson, setAfterJson] = useState('{}')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const [detail, setDetail] = useState<Approval | null>(null)

  const load = useCallback(async () => {
    try {
      setRows(await apiGet<Approval[]>('/api/v1/approvals?status=ALL'))
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '审批列表加载失败')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void load() }, [load])

  const create = async () => {
    try {
      await apiPost('/api/v1/approvals', {
        action, target,
        payloadJson: JSON.stringify({
          before: JSON.parse(beforeJson || '{}'),
          after: JSON.parse(afterJson || '{}'),
        }),
      })
      setNotice('审批请求已创建')
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '创建失败')
    }
  }

  const approve = async (id: number) => {
    if (busy) return
    if (!(await confirm({
      title: '审批通过',
      message: `确认审批通过 #${id}？此操作不可撤销。`,
      confirmLabel: '通过',
      danger: true,
    }))) return
    setBusy(true)
    try {
      await apiPost(`/api/v1/approvals/${id}/approve`, {})
      setNotice(`审批 ${id} 已通过`)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '审批失败')
    } finally {
      setBusy(false)
    }
  }

  const reject = async (id: number) => {
    if (busy) return
    if (!(await confirm({
      title: '拒绝审批',
      message: `拒绝审批 #${id}？`,
      confirmLabel: '拒绝',
      danger: true,
    }))) return
    setBusy(true)
    try {
      await apiPost(`/api/v1/approvals/${id}/reject`, {})
      setNotice(`审批 ${id} 已拒绝`)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '拒绝失败')
    } finally {
      setBusy(false)
    }
  }

  if (loading) return <PageSkeleton cards={2} />

  return (
    <Stack spacing={2} data-testid="approvals-page">
      <Box>
        <Typography variant="h5">变更审批</Typography>
        <Typography variant="caption" color="text.secondary">
          LIVE 环境部署激活需要另一名操作员审批；当前 SHADOW 仅记录不强制。
        </Typography>
      </Box>
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <TextField size="small" label="动作" value={action}
              onChange={(event) => setAction(event.target.value)} sx={{ width: 220 }} />
            <TextField size="small" label="目标（deployment id）" value={target}
              onChange={(event) => setTarget(event.target.value)} sx={{ width: 220 }} />
            <Button variant="outlined" disabled={!target} onClick={() => void create()}>发起审批</Button>
            <Button variant="outlined" onClick={() => void load()}>刷新</Button>
          </Stack>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <TextField size="small" multiline minRows={3} label="变更前 JSON"
              value={beforeJson} onChange={(event) => setBeforeJson(event.target.value)}
              sx={{ flex: 1 }} />
            <TextField size="small" multiline minRows={3} label="变更后 JSON"
              value={afterJson} onChange={(event) => setAfterJson(event.target.value)}
              sx={{ flex: 1 }} />
          </Stack>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>ID</TableCell><TableCell>动作</TableCell><TableCell>目标</TableCell>
                <TableCell>状态</TableCell><TableCell>发起人</TableCell><TableCell>审批人</TableCell>
                <TableCell>时间</TableCell><TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.approval_id} hover>
                  <TableCell>{row.approval_id}</TableCell>
                  <TableCell>{row.action}</TableCell>
                  <TableCell>{row.target}</TableCell>
                  <TableCell><Chip size="small" label={row.status}
                    color={row.status === 'APPROVED' ? 'success' : row.status === 'PENDING' ? 'warning' : 'default'} /></TableCell>
                  <TableCell>{row.requested_by}</TableCell>
                  <TableCell>{row.approved_by || '—'}</TableCell>
                  <TableCell>{new Date(row.created_at).toLocaleString('zh-CN')}</TableCell>
                  <TableCell align="right">
                    {row.status === 'PENDING' && (
                      <>
                        <Button size="small" onClick={() => setDetail(row)}>详情</Button>
                        <Button size="small" disabled={busy}
                          onClick={() => void approve(row.approval_id)}>通过</Button>
                        <Button size="small" color="error" disabled={busy}
                          onClick={() => void reject(row.approval_id)}>拒绝</Button>
                      </>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && <TableRow><TableCell colSpan={8} align="center">暂无审批</TableCell></TableRow>}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Dialog open={detail !== null} onClose={() => setDetail(null)} fullWidth maxWidth="sm">
        <DialogTitle>审批详情 #{detail?.approval_id}</DialogTitle>
        <DialogContent>
          <Stack spacing={1} sx={{ mt: 1 }}>
            {detail && [['动作', detail.action], ['目标', detail.target],
              ['状态', detail.status], ['发起人', detail.requested_by],
              ['审批人', detail.approved_by || '—'], ['时间', detail.created_at]]
              .map(([label, value]) => (
                <Stack key={label} direction="row" justifyContent="space-between">
                  <Typography variant="body2" color="text.secondary">{label}</Typography>
                  <Typography variant="body2">{value}</Typography>
                </Stack>
              ))}
            <Typography variant="caption" color="text.secondary">payload</Typography>
            <Box component="pre" sx={{ p: 1.5, maxHeight: 240, overflow: 'auto', bgcolor: 'action.hover', borderRadius: 1, fontSize: 11 }}>
              {detail?.payload_json
                ? (() => { try { return JSON.stringify(JSON.parse(detail.payload_json), null, 2) } catch { return detail.payload_json } })()
                : '{}'}
            </Box>
          </Stack>
        </DialogContent>
        <DialogActions><Button onClick={() => setDetail(null)}>关闭</Button></DialogActions>
      </Dialog>
    </Stack>
  )
}
