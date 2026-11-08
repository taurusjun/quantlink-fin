import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import { formatDateTime } from '../utils/format'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  MenuItem,
  Divider,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'

type AuditRow = {
  actor: string
  action: string
  target: string
  payload_json: string
  created_at: string
}

export default function Audit() {
  const [rows, setRows] = useState<AuditRow[]>([])
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<'API' | 'ERROR'>('API')
  const [dataError, setDataError] = useState('')
  const [search, setSearch] = useState('')
  const [actionFilter, setActionFilter] = useState('ALL')
  const [actorFilter, setActorFilter] = useState('')
  const [dateFilter, setDateFilter] = useState('')
  const [expanded, setExpanded] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    apiGet<AuditRow[]>('/api/v1/audit')
      .then((data) => {
        if (cancelled) return
        setRows(data)
        setSource('API')
        setLoading(false)
      })
      .catch(() => {
        if (cancelled) return
        setRows([])
        setSource('ERROR')
        setDataError('审计数据不可用')
        setLoading(false)
      })
    return () => { cancelled = true }
  }, [])

  const actions = Array.from(new Set(rows.map((row) => row.action))).sort()
  const visible = rows.filter((row) => {
    const day = String(row.created_at ?? '').slice(0, 10)
    return (actionFilter === 'ALL' || row.action === actionFilter)
      && (!actorFilter || row.actor.toLowerCase().includes(actorFilter.toLowerCase()))
      && (!dateFilter || day === dateFilter)
      && (!search || [row.actor, row.action, row.target, row.payload_json]
        .some((value) => String(value).toLowerCase().includes(search.toLowerCase())))
  })

  const exportCsv = () => {
    const header = ['created_at', 'actor', 'action', 'target', 'payload_json']
    const lines = [header.join(',')].concat(visible.map((row) => header
      .map((key) => `"${String((row as unknown as Record<string, unknown>)[key] ?? '').replace(/"/g, '""')}"`)
      .join(',')))
    const blob = new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `audit-${new Date().toISOString().slice(0, 10)}.csv`
    link.click()
    URL.revokeObjectURL(url)
  }

  if (loading) return <PageSkeleton variant="table" />

  return (
    <Stack spacing={2} data-testid="audit-page">
      <Box>
        <Typography variant="h5">审计日志</Typography>
        <Typography variant="caption" color="text.secondary">
          部署 / 手工单 / 策略变更 · 最近 100 条
        </Typography>
      </Box>

      {dataError && <Alert severity="error">{dataError}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }} alignItems="center">
            <Chip size="small" label={`${visible.length}/${rows.length} 条`} color="primary" />
            <Chip size="small" color={source === 'API' ? 'success' : 'error'} label={source} />
            <TextField size="small" label="搜索" value={search}
              onChange={(event) => setSearch(event.target.value)} sx={{ minWidth: 180 }} />
            <TextField size="small" select label="动作" value={actionFilter}
              onChange={(event) => setActionFilter(event.target.value)} sx={{ minWidth: 180 }}>
              <MenuItem value="ALL">全部动作</MenuItem>
              {actions.map((action) => <MenuItem key={action} value={action}>{action}</MenuItem>)}
            </TextField>
            <TextField size="small" label="操作者" value={actorFilter}
              onChange={(event) => setActorFilter(event.target.value)} sx={{ width: 150 }} />
            <TextField size="small" label="日期" type="date" value={dateFilter}
              onChange={(event) => setDateFilter(event.target.value)} InputLabelProps={{ shrink: true }}
              sx={{ width: 160 }} />
            <Button size="small" variant="outlined" onClick={exportCsv}>导出 CSV</Button>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="audit-table">
            <TableHead>
              <TableRow>
                <TableCell>时间</TableCell>
                <TableCell>操作者</TableCell>
                <TableCell>动作</TableCell>
                <TableCell>对象</TableCell>
                <TableCell>载荷</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {visible.map((row, index) => (
                <TableRow key={`${row.created_at}-${index}`} hover>
                  <TableCell>{formatDateTime(row.created_at)}</TableCell>
                  <TableCell>{row.actor}</TableCell>
                  <TableCell>
                    <Chip size="small" variant="outlined" label={row.action} />
                  </TableCell>
                  <TableCell>{row.target}</TableCell>
                  <TableCell sx={{ maxWidth: 420, cursor: 'pointer', overflow: 'hidden',
                    textOverflow: 'ellipsis', whiteSpace: expanded === `${row.created_at}-${index}` ? 'pre-wrap' : 'nowrap' }}
                    onClick={() => setExpanded(expanded === `${row.created_at}-${index}` ? null : `${row.created_at}-${index}`)}
                    title="点击展开/收起">
                    {row.payload_json}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
    </Stack>
  )
}
