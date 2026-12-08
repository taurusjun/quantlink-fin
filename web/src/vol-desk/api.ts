import { apiDelete, apiGet, apiPost, apiPut } from '../api/client'
import type {
  CarryStateEvent, DeskDetail, DeskOverview, DraftBody, TicketPreview, TicketRequest,
} from './types'

const base = '/api/v1/vol-desk'

export function fetchOverview() {
  return apiGet<DeskOverview>(`${base}/overview`)
}

export function fetchDetail(strategyId: string, expiry: number) {
  return apiGet<DeskDetail>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}`)
}

export function saveDraft(strategyId: string, expiry: number, body: DraftBody) {
  return apiPut<{ draft: DeskDetail['draft']; preview: null }>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}/draft`, body)
}

export function discardDraft(strategyId: string, expiry: number) {
  return apiDelete<{ discarded: number }>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}/draft`)
}

export function publishDraft(strategyId: string, expiry: number,
                             expectedDraftHash: string, expectedVersion: string) {
  return apiPost<{ version: string; pivotShiftVolPt: number }>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}/publish`,
    { expectedDraftHash, expectedVersion })
}

export function resetModel(strategyId: string, expiry: number, expectedVersion: string) {
  return apiPost<{ version: string }>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}/reset`,
    { expectedVersion })
}

export function previewTicket(strategyId: string, expiry: number, ticket: TicketRequest) {
  return apiPost<TicketPreview>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}/ticket/preview`,
    ticket)
}

export function submitTicket(strategyId: string, expiry: number, ticket: TicketRequest) {
  return apiPost<{ clientOrderId: number; status: string; duplicate?: boolean }>(
    `${base}/strategies/${encodeURIComponent(strategyId)}/expiries/${expiry}/ticket`,
    ticket, { 'Idempotency-Key': `carry-${strategyId}-${expiry}-${Date.now()}` })
}

/** The runner publishes this event once a second over `/ws/market`. */
export function isCarryState(value: Record<string, unknown>): value is CarryStateEvent {
  return value.type === 'carry_state' && typeof value.strategyId === 'string'
    && Array.isArray(value.expiries)
}
