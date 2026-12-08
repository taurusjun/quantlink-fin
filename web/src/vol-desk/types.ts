/** Wire contract of the volatility desk. Every value comes from the runner snapshot. */

export type OpenState =
  | 'PENDING_CONFIRM'
  | 'WATCHING'
  | 'BLOCKED'
  | 'NOT_RUNNING'

export type ContractSnapshot = {
  instrumentId: string
  code: string
  callPut: 'C' | 'P'
  strike: number
  k: number | null
  bid: number | null
  bidQty: number | null
  ask: number | null
  askQty: number | null
  ageMs: number | null
  bidIv: number | null
  askIv: number | null
  baseThetaVolPt: number | null
  thetaOverrideVolPt: number
  thetaVolPt: number | null
  bandWidthMult: number
  modelVol: number | null
  effectiveVol: number | null
  theo: number | null
  buyCap: number | null
  sellFloor: number | null
  tickSize: number
  ourBid: number | null
  ourBidQty: number | null
  ourAsk: number | null
  ourAskQty: number | null
  netQty: number | null
  delta: number | null
  opportunity: 'BUY' | 'SELL' | null
  checks: string[]
  failedChecks: string[]
}

export type CurveFit = {
  status: string
  strikes: number
  atmVol: number | null
  skew: number | null
  curvature: number | null
}

export type Band = {
  status: string
  halfWidthVolPt: number
  wingHalfWidthVolPt: number
}

export type ExpirySnapshot = {
  expiry: number
  underlyingId: string
  expiryDate: string
  forwardMid: number | null
  yearsToExpiry: number
  marketStatus: string
  curveStatus: string
  bandStatus: string
  openState: OpenState
  blockReasons: string[]
  model: CurveFit
  pivotShiftVolPt: number
  effectiveAtmVol: number | null
  band: Band
  gridK: number[] | null
  gridModel: number[] | null
  gridEffective: number[] | null
  gridBandLower: number[] | null
  gridBandUpper: number[] | null
  netDeltaLots: number | null
  buyOpportunities: number | null
  sellOpportunities: number | null
  contracts: ContractSnapshot[]
}

export type DraftPreview = {
  expiry: number
  draftHash: string
  pivotShiftVolPt: number
  effectiveAtmVol: number | null
  movedCount: number
  movedContracts: string[]
  gridEffective: number[]
}

export type CarryStateEvent = {
  type: 'carry_state'
  strategyId: string
  orsId?: string
  accountId?: string
  version: string
  revision: number
  asOf: string
  product: string
  productName: string
  mode: 'AUTO_QUOTE' | 'CONFIRM'
  expiries: ExpirySnapshot[]
  drafts: DraftPreview[]
  ageMs?: number
  stale?: boolean
}

export type DeskRow = {
  strategyId: string
  product: string
  productName: string
  version: string
  deploymentState: string
  stale: boolean
  stateAgeMs: number | null
  expiry: number
  underlyingId: string
  expiryDate?: string
  curveStatus?: string
  bandStatus?: string
  openState: OpenState
  blockReasons: string[]
  buyOpportunities: number | null
  sellOpportunities: number | null
  netDeltaLots: number | null
  opportunities?: OpportunityRow[]
}

export type OpportunityRow = {
  instrumentId: string
  code: string
  side: 'BUY' | 'SELL'
  price: number | null
  qty: number | null
  limit: number | null
}

export type DeskOverview = {
  asOf: string
  products: number
  productNames: string[]
  expiries: number
  pendingOpportunities: number
  riskHints: number
  rows: DeskRow[]
  opportunities: Array<OpportunityRow & {
    strategyId: string
    product: string
    productName: string
    expiry: number
  }>
  risks: Array<{
    strategyId: string
    product: string
    productName: string
    expiry: number
    blockReasons: string[]
  }>
}

export type OverrideNode = {
  thetaVolPt?: number | null
  bandWidthMult?: number | null
}

export type DeskDraft = {
  expiry: number
  draftHash: string
  pivotShiftVolPt: number
  contracts: Record<string, OverrideNode>
  updatedBy?: string
  updatedAt?: string | null
}

export type DeskStrategy = {
  id: string
  name: string
  version: string
  currentVersion: string
  deploymentState: string
  accountId: string | null
  orsId: string
  product: string
  productName: string
  autoQuote: boolean
}

export type BlotterOrder = {
  client_order_id: number
  instrument_id: string
  side: string
  offset_flag?: string
  price: number
  qty: number
  filled_qty: number
  status: string
  source?: string
  owner?: string
  error_msg?: string
  created_at: string
}

export type BlotterTrade = {
  trade_id: string
  client_order_id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  fee: number
  created_at: string
}

export type BlotterPosition = {
  instrument_id: string
  owner: string
  long_qty: number
  short_qty: number
  avg_price: number
  today_long?: number
  today_short?: number
  yesterday_long?: number
  yesterday_short?: number
}

export type DeskDetail = {
  asOf: string
  strategy: DeskStrategy
  expiry: ExpirySnapshot | null
  stale: boolean
  ageMs: number | null
  draft: DeskDraft | null
  preview: DraftPreview | null
  knownInstruments: string[]
  blotter: {
    orders: BlotterOrder[]
    trades: BlotterTrade[]
    positions: BlotterPosition[]
  }
}

export type TicketRequest = {
  instrumentId: string
  side: 'B' | 'S'
  price: number
  qty: number
  timeInForce: string
  expectedVersion: string
  reviewedMarketPrice: number | null
}

export type TicketPreview = {
  ok: boolean
  code: string
  message: string
  opportunity?: string
  limit?: number
  marketPrice?: number
  marketQty?: number
  theo?: number | null
  tickSize?: number
  version?: string
  manual?: Record<string, unknown>
}

export type DraftBody = {
  pivotShiftVolPt: number
  contracts: Record<string, { thetaVolPt?: number; bandWidthMult?: number }>
}
