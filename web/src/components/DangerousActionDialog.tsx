import { useEffect, useState } from 'react'
import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Stack,
  TextField,
  Typography,
} from '@mui/material'

/** Everything a trader needs before a lifecycle action is allowed to fire. */
export type DangerousActionSpec = {
  title: string
  action: string
  object: string
  environment: string
  account: string
  impact: string[]
  confirmLabel?: string
  /** When set, the trader must type this exact value (for example the strategy id). */
  requireText?: string
}

type Props = {
  spec: DangerousActionSpec | null
  onClose: () => void
  onConfirm: () => Promise<void> | void
}

const Row = ({ label, value }: { label: string; value: string }) => (
  <Stack direction="row" spacing={1}>
    <Typography variant="caption" color="text.secondary" sx={{ width: 56, flexShrink: 0 }}>
      {label}
    </Typography>
    <Typography variant="body2" sx={{ wordBreak: 'break-all' }}>{value}</Typography>
  </Stack>
)

export default function DangerousActionDialog({ spec, onClose, onConfirm }: Props) {
  const [text, setText] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => { setText('') }, [spec])

  const confirmed = !spec?.requireText || text.trim() === spec.requireText
  const close = () => { if (!busy) onClose() }

  return (
    <Dialog open={Boolean(spec)} onClose={close} fullWidth maxWidth="sm">
      {spec && (
        <>
          <DialogTitle>{spec.title}</DialogTitle>
          <DialogContent>
            <Stack spacing={1.5} sx={{ mt: 0.5 }}>
              <Alert severity="warning">
                该操作会改变策略运行状态，请先确认对象与影响面。
              </Alert>
              <Row label="动作" value={spec.action} />
              <Row label="对象" value={spec.object} />
              <Row label="环境" value={spec.environment} />
              <Row label="账户" value={spec.account} />
              <Box>
                <Typography variant="subtitle2" gutterBottom>影响面</Typography>
                <Stack component="ul" spacing={0.5} sx={{ m: 0, pl: 2.5 }}>
                  {spec.impact.map((line) => (
                    <Typography component="li" variant="body2" key={line}>{line}</Typography>
                  ))}
                </Stack>
              </Box>
              {spec.requireText && (
                <TextField
                  label={`输入 ${spec.requireText} 以确认`}
                  value={text}
                  onChange={(event) => setText(event.target.value)}
                  size="small"
                  fullWidth
                  autoFocus
                  error={text.length > 0 && !confirmed}
                  helperText={text.length > 0 && !confirmed ? '输入不匹配，不能执行' : undefined}
                />
              )}
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={close} disabled={busy}>取消</Button>
            <Button color="error" variant="contained" disabled={!confirmed || busy}
              onClick={async () => {
                setBusy(true)
                try {
                  await onConfirm()
                } finally {
                  setBusy(false)
                }
              }}>
              {busy ? '执行中…' : (spec.confirmLabel ?? '确认执行')}
            </Button>
          </DialogActions>
        </>
      )}
    </Dialog>
  )
}
