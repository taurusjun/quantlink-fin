import {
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

const strategies = [
  {
    id: 'TEST-STRAT-OPT-01',
    type: 'option_quoting',
    target: 'au2612',
    version: 'v0.1.0',
    status: 'ACTIVE',
    mode: 'SIM',
  },
  {
    id: 'TEST-STRAT-HEDGE-01',
    type: 'simple_hedging',
    target: 'au2612',
    version: 'v0.1.0',
    status: 'ACTIVE',
    mode: 'SIM',
  },
  {
    id: 'TEST-STRAT-PAIR-01',
    type: 'futures_pair',
    target: 'ag2612/ag2702',
    version: 'v0.1.0',
    status: 'SHADOW',
    mode: 'REPLAY',
  },
]

export default function Strategies() {
  return (
    <Stack spacing={2} data-testid="strategies-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">策略配置</Typography>
          <Typography variant="caption" color="text.secondary">
            配置 → 校验 → 部署 → 影子 → 激活 → 回滚
          </Typography>
        </Box>
        <Button variant="contained" size="small" data-testid="create-strategy">
          新建策略
        </Button>
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" label="全部 3" color="primary" />
            <Chip size="small" variant="outlined" label="ACTIVE 2" />
            <Chip size="small" variant="outlined" label="SHADOW 1" />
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
                    <Chip
                      size="small"
                      color={s.status === 'ACTIVE' ? 'success' : 'default'}
                      label={s.status}
                    />
                  </TableCell>
                  <TableCell>{s.mode}</TableCell>
                  <TableCell align="right">
                    <Button size="small">详情</Button>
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
    </Stack>
  )
}
