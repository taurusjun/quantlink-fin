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
  /** The centre at this strike against the current forward; null without a centre or off its grid. */
  centerVol: number | null
  /** The band half-width theta_c at this strike, tick floor included. */
  thetaC: number | null
  /** Tradable half-width: thetaC + 1.5 × this quote's half IV spread; null without a two-sided quote. */
  bandVol: number | null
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

/**
 * The fitted curve of one chain, as the runtime publishes it.
 *
 * <p>{@code raw} is the SVI skeleton, {@code instant} the single-frame curve
 * with the spline residual on top. They are equal when {@code residualOff} is
 * set: a frame whose quotes are too wide or too few to support a residual is
 * drawn as its skeleton alone, which is exactly what the market supports.</p>
 */
export type PanelFit = {
  atMs: number | null
  fitted: boolean
  /** True when the frame passed the liquidity gate, so the residual is applied. */
  normal: boolean
  residualOff: boolean
  /** Shrink factor on the residual; below 1 when it had to be pulled back for convexity. */
  alpha: number
  pointsInDomain: number
  pointsAtm: number
  liquidPoints: number
  liquidLeft: number
  liquidRight: number
  medianSpread: number
  spreadCap: number
  forward: number | null
  tau: number
  /** Log-moneyness of the grid; {@code strikes} is the same grid through the forward. */
  k: number[]
  strikes: number[]
  raw: number[] | null
  instant: number[] | null
}

/**
 * The scheme-D centre of one chain (research m17): a one-trading-day EMA of
 * the instant curve on a fixed log-moneyness grid, and its band
 * {@code thetaC = z·√((s_lag·fac)² + (s_loo·fac)²)}, both computed by the
 * runtime once per grid minute.
 *
 * <p>The centre service computes it and the panel only shows its latest frame
 * (docs/architecture/33 §4). {@code status}: {@code OFFLINE} (no frame from the
 * centre service yet), {@code UNSUPPORTED} (the research has no sessions or IV
 * prior for the product, see {@code error}), {@code SEEDING} (no frame has
 * converged yet), {@code WARMING} (seeded less than four trading days ago) or
 * {@code READY}.</p>
 */
export type PanelCenter = {
  status: 'OFFLINE' | 'UNSUPPORTED' | 'SEEDING' | 'WARMING' | 'READY'
  error?: string
  /** Milliseconds since the centre service's last frame arrived. */
  frameAgeMs?: number
  /** No frame for over three minutes: the centre service is late or down; the last one is kept. */
  stale?: boolean
  /** Revision of the manual centre adjustments in this frame (0: none). */
  adjustRevision?: number
  product?: string
  halfLifeS?: number
  floorLag?: number
  floorLoo?: number
  spreadRef?: number | null
  thin?: boolean
  spreadMult?: number
  /** The options' price tick the band's tick floor uses, from the instrument master. */
  optionTick?: number
  atMs?: number
  tradingDay?: string
  seedDay?: string
  /** Calibration samples currently in the rolling window. */
  records?: number
  forward?: number
  tau?: number
  z?: number
  sLag?: number[]
  sLoo?: number[]
  k?: number[]
  strikes?: number[]
  /** The centre at each point of {@code strikes}, the manual adjustment included. */
  center?: number[]
  thetaC?: number[]
  /** With an adjustment in force: the fitted centre on the same points, before it. */
  centerRaw?: number[]
  /** With an adjustment in force: its knots, offset at each strike as a decimal (33 §5). */
  adjustStrikes?: number[]
  adjustOffsets?: number[]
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
  /** Absent on snapshots stored before the curve existed. */
  fit?: PanelFit | null
  /** Absent on snapshots stored before the centre existed. */
  center?: PanelCenter | null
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
