import { apiGet } from '../api/client'
import type { OptionPanelChain, OptionPanelChainSummary } from './types'

const base = '/api/v1/option-panel'

/** Which chains the control plane has a stored snapshot for. */
export function fetchChains() {
  return apiGet<OptionPanelChainSummary[]>(base)
}

/** One chain exactly as the runtime published it. */
export function fetchChain(chainId: string) {
  return apiGet<OptionPanelChain>(`${base}/${encodeURIComponent(chainId)}`)
}

/** The runner publishes one event per chain per second over `/ws/market`. */
export function isOptionPanelChain(value: Record<string, unknown>): value is OptionPanelChain {
  return value.type === 'option_panel'
    && typeof value.chainId === 'string'
    && Array.isArray(value.options)
    && typeof value.version === 'number'
}
