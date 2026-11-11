import { Chip } from '@mui/material'
import { useMarketData } from '../hooks/useMarketData'

/**
 * The shell must not render a venue-less price. Quotes are only valid inside a
 * concrete strategy/account counterparty scope, so this header only reports
 * the WebSocket state.
 */
export default function MarketTicker() {
  const { connected } = useMarketData()
  return (
    <Chip
      size="small"
      color={connected ? 'success' : 'default'}
      label={connected ? '行情 WS' : '行情离线'}
      sx={{ height: 20, fontSize: 10 }}
    />
  )
}
