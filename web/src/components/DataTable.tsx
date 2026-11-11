import type { ReactNode } from 'react'
import { Table, TableContainer } from '@mui/material'

/**
 * Wide trading tables scroll inside their card instead of widening the page.
 * At 900px this keeps every action reachable while the page itself stays fixed.
 */
export default function DataTable({ children }: { children: ReactNode }) {
  return (
    <TableContainer sx={{ overflowX: 'auto', maxWidth: '100%' }}>
      <Table size="small">{children}</Table>
    </TableContainer>
  )
}
