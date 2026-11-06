import {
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

type Row = {
  strike: number
  callBid: number
  callAsk: number
  callIV: number
  putBid: number
  putAsk: number
  putIV: number
}

const rows: Row[] = [
  { strike: 880, callBid: 40.2, callAsk: 41.0, callIV: 0.221, putBid: 2.1, putAsk: 2.5, putIV: 0.245 },
  { strike: 900, callBid: 26.4, callAsk: 27.2, callIV: 0.205, putBid: 6.4, putAsk: 6.9, putIV: 0.228 },
  { strike: 920, callBid: 15.8, callAsk: 16.5, callIV: 0.192, putBid: 14.2, putAsk: 14.9, putIV: 0.213 },
  { strike: 940, callBid: 8.4, callAsk: 9.0, callIV: 0.187, putBid: 26.1, putAsk: 27.0, putIV: 0.205 },
  { strike: 960, callBid: 4.1, callAsk: 4.6, callIV: 0.191, putBid: 41.8, putAsk: 42.7, putIV: 0.219 },
]

const fmt = (v: number) => v.toFixed(2)

export default function OptionChain() {
  return (
    <Stack spacing={2} data-testid="option-chain-page">
      <Box>
        <Typography variant="h5">期权链</Typography>
        <Typography variant="caption" color="text.secondary">
          au2612 · 2026-12 · synthetic=true · 平值 IV 18% + 简单 skew
        </Typography>
      </Box>

      <Stack direction="row" spacing={1}>
        <Chip size="small" color="success" label="行情正常" />
        <Chip size="small" variant="outlined" label="标的 au2612 918.42" />
        <Chip size="small" variant="outlined" label="组合 Delta +128.4" />
        <Chip size="small" variant="outlined" label="组合 Vega -3,240" />
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="subtitle1">au2612 期权链</Typography>
            <Typography variant="caption" color="text.secondary">
              Call / Put · bid/ask · IV
            </Typography>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="option-chain-table">
            <TableHead>
              <TableRow>
                <TableCell colSpan={3} align="center">
                  Call
                </TableCell>
                <TableCell align="center">Strike</TableCell>
                <TableCell colSpan={3} align="center">
                  Put
                </TableCell>
              </TableRow>
              <TableRow>
                <TableCell align="right">Bid</TableCell>
                <TableCell align="right">Ask</TableCell>
                <TableCell align="right">IV</TableCell>
                <TableCell align="center">K</TableCell>
                <TableCell align="right">Bid</TableCell>
                <TableCell align="right">Ask</TableCell>
                <TableCell align="right">IV</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((r) => (
                <TableRow key={r.strike} hover>
                  <TableCell align="right">{fmt(r.callBid)}</TableCell>
                  <TableCell align="right">{fmt(r.callAsk)}</TableCell>
                  <TableCell align="right">{(r.callIV * 100).toFixed(1)}%</TableCell>
                  <TableCell align="center" sx={{ fontWeight: 600 }}>
                    {r.strike}
                  </TableCell>
                  <TableCell align="right">{fmt(r.putBid)}</TableCell>
                  <TableCell align="right">{fmt(r.putAsk)}</TableCell>
                  <TableCell align="right">{(r.putIV * 100).toFixed(1)}%</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              波动率微笑
            </Typography>
            <Box
              data-testid="vol-smile-placeholder"
              sx={{
                height: 180,
                border: 1,
                borderColor: 'divider',
                borderRadius: 1,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'text.secondary',
              }}
            >
              ECharts 波动率曲面（T-018 接入）
            </Box>
          </CardContent>
        </Card>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              报价 Ladder
            </Typography>
            <Stack spacing={1}>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">我们的 Call 920</Typography>
                <Typography variant="body2">15.80 / 16.50</Typography>
              </Stack>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">市场 Call 920</Typography>
                <Typography variant="body2">15.70 / 16.60</Typography>
              </Stack>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">我们的 Put 900</Typography>
                <Typography variant="body2">6.40 / 6.90</Typography>
              </Stack>
              <Divider />
              <Typography variant="caption" color="text.secondary">
                报价状态：双边 · 未穿价 · 库存偏置 -0.02
              </Typography>
            </Stack>
          </CardContent>
        </Card>
      </Box>
    </Stack>
  )
}
