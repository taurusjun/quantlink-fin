import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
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

  if (loading) return <PageSkeleton cards={3} />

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
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" label={`${rows.length} 条`} color="primary" />
            <Chip size="small" color={source === 'API' ? 'success' : 'error'} label={source} />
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
              {rows.map((row, index) => (
                <TableRow key={`${row.created_at}-${index}`} hover>
                  <TableCell>{new Date(row.created_at).toLocaleString('zh-CN')}</TableCell>
                  <TableCell>{row.actor}</TableCell>
                  <TableCell>
                    <Chip size="small" variant="outlined" label={row.action} />
                  </TableCell>
                  <TableCell>{row.target}</TableCell>
                  <TableCell sx={{ maxWidth: 420, overflow: 'hidden', textOverflow: 'ellipsis' }}>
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
