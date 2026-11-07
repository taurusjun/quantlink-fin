import { useEffect, useState } from 'react'
import { apiDelete, apiGet, apiPut } from '../api/client'
import CommonConfigFields, {
  commonConfigToValues,
  commonValuesToPayload,
  type CommonConfigData,
} from './CommonConfigFields'
import {
  Alert,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
} from '@mui/material'

export default function CommonConfigDialog({
  strategyId,
  global = false,
  open,
  onClose,
  onSaved,
}: {
  strategyId: string
  global?: boolean
  open: boolean
  onClose: () => void
  onSaved?: () => void
}) {
  const [values, setValues] = useState<Record<string, string>>({})
  const [source, setSource] = useState<'GLOBAL' | 'OVERRIDE'>('GLOBAL')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const endpoint = global
    ? '/api/v1/common-config/defaults'
    : `/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`

  useEffect(() => {
    if (!open) return
    setError('')
    apiGet<CommonConfigData>(endpoint)
      .then((data) => {
        setValues(commonConfigToValues(data))
        setSource(global ? 'GLOBAL' : (data.source === 'OVERRIDE' ? 'OVERRIDE' : 'GLOBAL'))
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载通用参数失败'))
  }, [open, endpoint, global])

  const save = async () => {
    setBusy(true)
    setError('')
    try {
      await apiPut(endpoint, commonValuesToPayload(values))
      onSaved?.()
      onClose()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存通用参数失败')
    } finally {
      setBusy(false)
    }
  }

  const reset = async () => {
    if (global) return
    setBusy(true)
    setError('')
    try {
      await apiDelete(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`)
      onSaved?.()
      onClose()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '恢复全局默认失败')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{global ? '全局通用参数' : `策略通用参数 · ${strategyId}`}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 1.5 }}>{error}</Alert>}

        <Alert severity={global ? 'info' : source === 'GLOBAL' ? 'warning' : 'info'} sx={{ mb: 2 }}>
          {global
            ? '这里保存全局默认值。所有没有单独覆盖的策略都会继承这组参数。'
            : source === 'GLOBAL'
              ? '当前策略继承全局默认值。保存后会创建该策略自己的覆盖配置。'
              : '当前策略使用自己的覆盖配置，不再继承全局默认值。'}
        </Alert>

        <CommonConfigFields
          values={values}
          onChange={(key, value) => setValues((current) => ({ ...current, [key]: value }))}
        />
      </DialogContent>
      <DialogActions>
        {!global && source === 'OVERRIDE' && (
          <Button color="warning" onClick={() => void reset()} disabled={busy}>
            恢复全局默认
          </Button>
        )}
        <Button onClick={onClose} disabled={busy}>取消</Button>
        <Button variant="contained" onClick={() => void save()} disabled={busy}>
          {global ? '保存全局默认' : '保存策略覆盖'}
        </Button>
      </DialogActions>
    </Dialog>
  )
}
