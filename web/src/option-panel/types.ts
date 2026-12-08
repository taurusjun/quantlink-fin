/** Wire format of the option panel snapshots the runtime publishes. */

/** One option's quoted state and the vols implied by its best bid and ask. */
export type OptionQuoteRow = {
  instrumentId: string
  call: boolean
  strike: number
  bid: number | null
  bidQty: number
  ask: number | null
  askQty: number
  bidVol: number | null
  askVol: number | null
  midVol: number | null
  /** True when the bid is at or above the ask: shown, never hidden. */
  crossed: boolean
  last: number | null
  volume: number
  openInterest: number
  upperLimit: number | null
  lowerLimit: number | null
  eventTimeMs: number
  /** Age of the contract's last state at the moment of publication. */
  ageMs: number
}

export type FuturesQuote = {
  instrumentId: string
  bid: number | null
  bidQty: number
  ask: number | null
  askQty: number
  mid: number | null
  last: number | null
  volume: number
  openInterest: number
  eventTimeMs: number
  ageMs: number
  /** States received for this contract so far. */
  ticks: number
}

/** What is wrong with the data, straight from the runtime. */
export type PanelAlarm = {
  code: 'FEED_DISCONNECTED' | 'REDIS_BOOTSTRAP_FAILED' | 'FUTURES_FEED_LOST' | string
  chainId: string | null
  sinceMs: number | null
  silentMs: number | null
  detail: string | null
}

export type PanelFeed = {
  state: 'CONNECTING' | 'UP' | 'DOWN' | 'REFUSED'
  lastError: string
  sessions: number
  downSinceMs: number | null
}

export type PanelBootstrap = {
  atMs: number | null
  millis: number
  error: string
  redisContracts: number
  /** Cached quote-center states that contradicted a newer Redis record and were dropped. */
  redisKept: number
  /** Cached quote-center states that were newer than the Redis record. */
  feedNewer: number
  sameBook: number
  onlyFeed: number
}

/** One chain as the runner publishes it. */
export type OptionPanelChain = {
  type: 'option_panel'
  chainId: string
  version: number
  publishedAt: number
  tradingDay: number | null
  expiryDate: string
  years: number
  rate: number
  expectedTicks: boolean
  futures: FuturesQuote | null
  feed: PanelFeed
  bootstrap: PanelBootstrap
  alarms: PanelAlarm[]
  options: OptionQuoteRow[]
  /** Set by the control plane on the forwarded event. */
  ageMs?: number
}

/** Summary row of `GET /api/v1/option-panel`. */
export type OptionPanelChainSummary = {
  chain_id: string
  underlying_id: string
  trading_day: number | null
  expiry_date: string | null
  version: number
  published_at: string
  received_at: string
  contract_count: number
  ageMs: number
}

export const PANEL_ALARM_LABELS: Record<string, string> = {
  FEED_DISCONNECTED: '行情连接断开',
  REDIS_BOOTSTRAP_FAILED: '首屏快照读取失败',
  FUTURES_FEED_LOST: '期货断流',
}

/** A snapshot older than this is shown as stale; the runner publishes once a second. */
export const PANEL_LIVE_TTL_MS = 5_000
