import { Box, Skeleton, Stack } from '@mui/material'

export default function PageSkeleton({ cards = 4 }: { cards?: number }) {
  return (
    <Stack spacing={2} data-testid="page-skeleton">
      <Skeleton variant="text" width={180} height={40} />
      <Box sx={{ display: 'grid', gridTemplateColumns: `repeat(${cards}, minmax(0, 1fr))`, gap: 2 }}>
        {Array.from({ length: cards }).map((_, index) => (
          <Skeleton key={index} variant="rounded" height={104} />
        ))}
      </Box>
      <Skeleton variant="rounded" height={320} />
    </Stack>
  )
}
