import type { ReactNode } from 'react'
import { Box, Stack, Typography } from '@mui/material'

/** One header shape for every trading page: title, one-line purpose, inline actions. */
export default function PageHeader({ title, subtitle, actions }: {
  title: string
  subtitle?: string
  actions?: ReactNode
}) {
  return (
    <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
      alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
      <Box>
        <Typography variant="h5">{title}</Typography>
        {subtitle && (
          <Typography variant="body2" color="text.secondary">{subtitle}</Typography>
        )}
      </Box>
      {actions && (
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
          {actions}
        </Stack>
      )}
    </Stack>
  )
}
