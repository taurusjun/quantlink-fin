import { apiPost } from '../api/client'

export type IndicatorCopySource = {
  id: string
  name: string
  indicator_type: string
  symbol?: string
  strategy_id?: string | null
  unit?: string
  params_json?: string
  warning_threshold?: number | null
  critical_threshold?: number | null
}

type CloneOptions = {
  strategyId: string
  sourceIds: string[]
  indicators: IndicatorCopySource[]
  namePrefix: string
  symbol: string
  idSuffix?: string
}

/**
 * Copies every selected indicator that is not already owned by the target
 * strategy, and returns the ids that should be written into config_json.
 * Global indicators become strategy-private copies; foreign private indicators
 * are copied as well, so a config never references another strategy's producer.
 */
export async function cloneIndicatorsForStrategy({
  strategyId,
  sourceIds,
  indicators,
  namePrefix,
  symbol,
  idSuffix,
}: CloneOptions): Promise<string[]> {
  const result: string[] = []
  let index = 0
  for (const id of sourceIds) {
    if (result.includes(id)) continue
    const source = indicators.find((row) => row.id === id)
    if (!source) continue
    if (source.strategy_id === strategyId) {
      result.push(id)
      continue
    }
    index += 1
    const type = source.indicator_type.toLowerCase()
    const copyId = idSuffix
      ? `${strategyId}-${type}-edit-${idSuffix}-${index}`
      : `${strategyId}-${type}-${index}`
    await apiPost('/api/v1/indicators', {
      id: copyId,
      name: `${namePrefix} · ${source.name}`,
      indicatorType: source.indicator_type,
      symbol,
      strategyId,
      timeframe: '1m',
      paramsJson: source.params_json ?? '{}',
      unit: source.unit ?? '',
      warningThreshold: source.warning_threshold ?? null,
      criticalThreshold: source.critical_threshold ?? null,
      enabled: true,
    })
    result.push(copyId)
  }
  return result
}
