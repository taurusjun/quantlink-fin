import { useCallback, useEffect, useState } from 'react'
import { apiGetOrCache, apiPost } from '../api/client'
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
  Divider,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'

type StrategyRow = {
  id: string
  type: string
  target: string
  version: string
  status: string
  mode: string
}

type ApiStrategy = {
  id: string
  strategy_type: string
  status: string
  version: string
  config_json: string
}

const mockStrategies: StrategyRow[] = [
  { id: 'TEST-STRAT-OPT-01', type: 'option_quoting', target: 'au2612', version: 'v0.1.0', status: 'ACTIVE', mode: 'SIM' },
  { id: 'TEST-STRAT-HEDGE-01', type: 'simple_hedging', target: 'au2612', version: 'v0.1.0', status: 'ACTIVE', mode: 'SIM' },
  { id: 'TEST-STRAT-PAIR-01', type: 'futures_pair', target: 'ag2612/ag2702', version: 'v0.1.0', status: 'SHADOW', mode: 'REPLAY' },
]

export default function Strategies() {
  const [strategies, setStrategies] = useState<StrategyRow[]>(mockStrategies)
  const [source, setSource] = useState<'MOCK' | 'API' | 'OFFLINE'>('MOCK')
  const [open, setOpen] = useState(false)
  const [name, setName] = useState('STRAT-NEW-01')
  const [strategyType, setStrategyType] = useState('OPTION_QUOTING')
  const [config, setConfig] = useState('{"underlying":"au2612"}')
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const reload = useCallback(async () => {
    try {
      const result = await apiGetOrCache<ApiStrategy[]>('/api/v1/strategies', 'strategies')
      const rows = result.data
      setStrategies(rows.map((row) => {
        let target = '-'
        try {
          const parsed = JSON.parse(row.config_json) as { underlying?: string }
          target = parsed.underlying ?? '-'
        } catch {
          target = '-'
        }
        return {
          id: row.id,
          type: row.strategy_type,
          target,
          version: row.version,
          status: row.status,
          mode: row.status === 'ACTIVE' ? 'SIM' : 'REPLAY',
        }
      }))
      setSource(result.source)
    } catch {
      setSource('MOCK')
    }
  }, [])

  useEffect(() => {
    void reload()
  }, [reload])

  const createStrategy = async () => {
    setError('')
    try {
      await apiPost('/api/v1/strategies', {
        name,
        strategyType,
        status: 'DRAFT',
        version: 'v0.1.0',
        configJson: config,
      })
      setOpen(false)
      setNotice(`已创建 ${name}`)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '创建失败')
    }
  }

  const deploy = async (row: StrategyRow) => {
    setError('')
    try {
      await apiPost('/api/v1/deployments', {
        strategyId: row.id,
        version: row.version,
        target: 'sim-1',
        mode: 'SHADOW',
      })
      setNotice(`已提交部署：${row.id} → SHADOW`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '部署失败')
    }
  }

  return (
    <Stack spacing={2} data-testid="strategies-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">策略配置</Typography>
          <Typography variant="caption" color="text.secondary">
            配置 → 校验 → 部署 → 影子 → 激活 → 回滚
          </Typography>
        </Box>
        <Button variant="contained" size="small" data-testid="create-strategy" onClick={() => setOpen(true)}>
          新建策略
        </Button>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" label={`全部 ${strategies.length}`} color="primary" />
            <Chip size="small" variant="outlined" label={`ACTIVE ${strategies.filter((s) => s.status === 'ACTIVE').length}`} />
            <Chip size="small" variant="outlined" label={`SHADOW ${strategies.filter((s) => s.status === 'SHADOW').length}`} />
            <Chip size="small" color={source === 'API' ? 'success' : source === 'OFFLINE' ? 'warning' : 'default'} label={source} />
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="strategy-table">
            <TableHead>
              <TableRow>
                <TableCell>策略 ID</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>标的</TableCell>
                <TableCell>版本</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>模式</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {strategies.map((s) => (
                <TableRow key={s.id} hover>
                  <TableCell>{s.id}</TableCell>
                  <TableCell>{s.type}</TableCell>
                  <TableCell>{s.target}</TableCell>
                  <TableCell>{s.version}</TableCell>
                  <TableCell>
                    <Chip size="small" color={s.status === 'ACTIVE' ? 'success' : 'default'} label={s.status} />
                  </TableCell>
                  <TableCell>{s.mode}</TableCell>
                  <TableCell align="right">
                    <Button size="small" onClick={() => void deploy(s)}>部署</Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>
            最近部署
          </Typography>
          <Stack spacing={1.2}>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">TEST-STRAT-OPT-01 · v0.1.0</Typography>
              <Chip size="small" color="success" label="部署成功" />
            </Stack>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">TEST-STRAT-HEDGE-01 · v0.1.0</Typography>
              <Chip size="small" color="success" label="部署成功" />
            </Stack>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">TEST-STRAT-PAIR-01 · v0.1.0</Typography>
              <Chip size="small" color="warning" label="影子模式" />
            </Stack>
          </Stack>
        </CardContent>
      </Card>

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>新建策略</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField size="small" label="策略 ID" value={name}
              onChange={(e) => setName(e.target.value)} />
            <TextField size="small" select label="类型" value={strategyType}
              onChange={(e) => setStrategyType(e.target.value)}>
              <MenuItem value="OPTION_QUOTING">OPTION_QUOTING</MenuItem>
              <MenuItem value="SIMPLE_HEDGING">SIMPLE_HEDGING</MenuItem>
              <MenuItem value="FUTURES_PAIR">FUTURES_PAIR</MenuItem>
            </TextField>
            <TextField size="small" label="配置 JSON" value={config}
              onChange={(e) => setConfig(e.target.value)} multiline minRows={3} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>取消</Button>
          <Button variant="contained" onClick={() => void createStrategy()}>创建</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
