import { useEffect, useState } from 'react'
import { Chip, type ChipProps } from '@mui/material'

export type DeployEnv = 'shadow' | 'prod' | 'unknown'
export type DeployEnvState = DeployEnv | 'loading'

export type DeployEnvCopy = {
  shortLabel: string
  fullLabel: string
  titlePrefix: string
  description: string
  chipColor: ChipProps['color']
  chipVariant: ChipProps['variant']
}

export const DEPLOY_ENV_COPY: Record<DeployEnv, DeployEnvCopy> = {
  shadow: {
    shortLabel: '测试 · SHADOW',
    fullLabel: '测试环境 · SHADOW',
    titlePrefix: '[测试]',
    description: '模拟数据，非真实资金',
    chipColor: 'warning',
    chipVariant: 'outlined',
  },
  prod: {
    shortLabel: '正式 · PROD',
    fullLabel: '正式环境 · PROD',
    titlePrefix: '[正式]',
    description: '真实资金，操作前请确认环境',
    chipColor: 'error',
    chipVariant: 'filled',
  },
  unknown: {
    shortLabel: '环境未知',
    fullLabel: '部署环境未知',
    titlePrefix: '[环境未知]',
    description: '无法确认当前部署环境',
    chipColor: 'default',
    chipVariant: 'outlined',
  },
}

let cache: Promise<DeployEnv> | null = null

export function resetDeployEnvCache() {
  cache = null
}

export function fetchDeployEnv(): Promise<DeployEnv> {
  if (!cache) {
    cache = fetch('/api/v1/health', { headers: { Accept: 'application/json' } })
      .then(async (response) => {
        if (!response.ok) return 'unknown' as DeployEnv
        const body = await response.json() as { deployEnv?: string }
        const value = String(body.deployEnv ?? '').toLowerCase()
        return value === 'shadow' || value === 'prod' ? value : 'unknown' as DeployEnv
      })
      .catch(() => 'unknown' as DeployEnv)
  }
  return cache
}

export function useDeployEnv(): DeployEnvState {
  const [deployEnv, setDeployEnv] = useState<DeployEnvState>('loading')
  useEffect(() => {
    let active = true
    fetchDeployEnv().then((value) => {
      if (active) setDeployEnv(value)
    })
    return () => { active = false }
  }, [])
  useEffect(() => {
    if (deployEnv !== 'loading') document.documentElement.dataset.deployEnv = deployEnv
  }, [deployEnv])
  return deployEnv
}

export function deployEnvCopy(env: DeployEnvState): DeployEnvCopy {
  return env === 'loading' ? { ...DEPLOY_ENV_COPY.unknown, shortLabel: '环境确认中', fullLabel: '部署环境确认中', titlePrefix: '[部署环境确认中]', description: '正在确认当前部署环境' } : DEPLOY_ENV_COPY[env]
}

export default function DeployEnvBadge({
  env,
  compact = false,
  testId,
  sx,
}: {
  env: DeployEnvState
  compact?: boolean
  testId?: string
  sx?: ChipProps['sx']
}) {
  const copy = deployEnvCopy(env)
  return (
    <Chip
      size="small"
      color={env === 'prod' ? 'error' : env === 'shadow' ? 'warning' : 'default'}
      variant={env === 'prod' ? 'filled' : 'outlined'}
      label={compact ? copy.shortLabel : copy.fullLabel}
      data-testid={testId}
      data-deploy-env={env === 'loading' ? 'unknown' : env}
      sx={{ fontWeight: 700, letterSpacing: 0.2, flexShrink: 0, ...sx }}
    />
  )
}
