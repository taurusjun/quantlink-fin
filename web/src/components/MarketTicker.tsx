import { Chip, Stack, Typography } from '@mui/material'
import { useMarketData } from '../hooks/useMarketData'
import { tokens } from '../theme/tokens'

export default function MarketTicker() {
  const { ticks, connected } = useMarketData()
  const instruments = ['au2612', 'ag2612']
  return (
    <Stack direction="row" spacing={1.5} alignItems="center">
      <Chip
        size="small"
        color={connected ? 'success' : 'default'}
        label={connected ? '行情 WS' : '行情离线'}
        sx={{ height: 20, fontSize: 10 }}
      />
      {instruments.map((instrument) => {
        const tick = ticks[instrument]
        if (!tick) {
          return (
            <Typography key={instrument} variant="caption" color="text.secondary">
              {instrument} —
            </Typography>
          )
        }
        if (!Number.isFinite(tick.lastPrice) || !Number.isFinite(tick.bidPrice)
          || !Number.isFinite(tick.askPrice) || !Number.isFinite(tick.changePct)) {
          return (
            <Typography key={instrument} variant="caption" color="text.secondary">
              {instrument} —
            </Typography>
          )
        }
        const up = tick.changePct >= 0
        return (
          <Stack key={instrument} direction="row" spacing={0.5} alignItems="baseline">
            <Typography variant="caption" color="text.secondary">{instrument}</Typography>
            <Typography
              variant="caption"
              sx={{ fontWeight: 700, fontVariantNumeric: 'tabular-nums', color: up ? tokens.up : tokens.down }}
            >
              {tick.lastPrice.toFixed(2)}
            </Typography>
            <Typography variant="caption" sx={{ color: up ? tokens.up : tokens.down }}>
              {up ? '+' : ''}{tick.changePct.toFixed(2)}%
            </Typography>
            <Typography variant="caption" color="text.secondary">
              {tick.bidPrice.toFixed(2)}/{tick.askPrice.toFixed(2)}
            </Typography>
            <Chip
              size="small"
              variant="outlined"
              label={tick.source === 'external' ? 'CTP' : 'SIM'}
              sx={{ height: 16, fontSize: 9 }}
            />
          </Stack>
        )
      })}
    </Stack>
  )
}
