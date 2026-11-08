import { Box, Skeleton, Stack } from '@mui/material'

type Variant = 'dashboard' | 'table' | 'chain' | 'detail'

export default function PageSkeleton({ cards = 4, variant = 'dashboard' }:
  { cards?: number; variant?: Variant }) {
  return (
    <Stack spacing={2} data-testid="page-skeleton">
      <Skeleton variant="text" width={180} height={40} />
      {variant === 'table' && (
        <Stack spacing={1}>
          {Array.from({ length: 10 }).map((_, index) => (
            <Skeleton key={index} variant="rounded" height={34} />
          ))}
        </Stack>
      )}
      {variant === 'chain' && (
        <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 120px 1fr', gap: 1 }}>
          {Array.from({ length: 12 }).map((_, index) => (
            <Skeleton key={index} variant="rounded" height={30} />
          ))}
        </Box>
      )}
      {(variant === 'dashboard' || variant === 'detail') && (
        <>
          <Box sx={{ display: 'grid', gridTemplateColumns: `repeat(${cards}, minmax(0, 1fr))`, gap: 2 }}>
            {Array.from({ length: cards }).map((_, index) => (
              <Skeleton key={index} variant="rounded" height={104} />
            ))}
          </Box>
          <Skeleton variant="rounded" height={variant === 'detail' ? 220 : 320} />
        </>
      )}
    </Stack>
  )
}
