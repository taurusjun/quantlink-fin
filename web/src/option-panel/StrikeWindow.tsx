import { useCallback, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { defaultRangeExtractor, useVirtualizer, type Range } from '@tanstack/react-virtual'
import { Box, Button, Table, TableBody, TableCell, TableContainer, TableRow } from '@mui/material'
import type { StrikeRow } from './OptionPanelChain'
import type { LegView } from './LegControlParts'
import { receiptStage, type DeskOrder } from './legControls'

const filters = ['全部', 'ATM±10', '持仓', '挂单', '异常'] as const
type Filter = typeof filters[number]

export function StrikeWindow({ rows, legs, orders, atm, focus, visit, controlled, header, children }: {
  rows: StrikeRow[]
  legs: Map<string, LegView>
  orders?: DeskOrder[]
  atm: number | null
  focus?: number
  /** Changes on every navigation: going to the same strike again scrolls to it again. */
  visit: string
  controlled: boolean
  header: ReactNode
  children: (row: StrikeRow, index: number, measure: (row: HTMLTableRowElement | null) => void) => ReactNode
}) {
  const box = useRef<HTMLDivElement>(null)
  const [filter, setFilter] = useState<Filter>('全部')
  const [editing, setEditing] = useState<number | null>(null)
  const [target, setTarget] = useState<{ strike: number | null } | null>(null)
  const flags = useMemo(() => {
    const failed = new Set(orders?.filter(o => ['REJECTED', 'ACK_TIMEOUT', 'CANCEL_FAILED'].includes(o.status))
      .map(o => o.instrument_id))
    return rows.map(row => {
      const quotes = [row.call, row.put]
      const views = quotes.map(q => q && legs.get(q.instrumentId))
      return {
        持仓: views.some(v => !!v?.status?.position),
        挂单: views.some(v => !!v?.orders?.length),
        异常: quotes.some(q => q && (q.crossed || failed.has(q.instrumentId))) ||
          views.some(v => v?.last && v.last.revision === v.control?.revision &&
            ['TIMEOUT', 'REJECTED'].includes(receiptStage(v.last))),
      }
    })
  }, [rows, legs, orders])
  const middle = rows.findIndex(r => r.strike === atm)
  const filtered = useMemo(() => rows.filter((r, i) => r.strike === editing || filter === '全部' ||
    (filter === 'ATM±10' ? middle >= 0 && Math.abs(i - middle) <= 10 : flags[i][filter])),
  [rows, editing, filter, middle, flags])
  const pinned = filtered.findIndex(r => r.strike === editing)
  const rangeExtractor = useCallback((range: Range) => {
    const indexes = defaultRangeExtractor(range)
    if (pinned >= 0 && !indexes.includes(pinned)) indexes.push(pinned)
    return indexes.sort((a, b) => a - b)
  }, [pinned])
  const itemKey = useCallback((index: number) => filtered[index].strike, [filtered])
  const virtual = useVirtualizer<HTMLDivElement, HTMLTableRowElement>({
    count: filtered.length,
    getScrollElement: () => box.current,
    getItemKey: itemKey,
    estimateSize: () => 48,
    overscan: 5,
    rangeExtractor,
  })
  // Centre once at entry, or on an explicit jump. A moving ATM must not pull
  // the viewport away from a strike the trader is reading or editing.
  const opened = useRef(false)
  const previousFocus = useRef({ focus, visit })
  useLayoutEffect(() => {
    if (previousFocus.current.focus !== focus || previousFocus.current.visit !== visit) {
      previousFocus.current = { focus, visit }
      if (focus != null) {
        setFilter('全部')
        setTarget({ strike: focus })
        return
      }
    }
    if (!target && opened.current) return
    if (!filtered.length) return
    const strike = target ? target.strike : focus ?? atm
    if (!target && strike == null) return
    const index = filtered.findIndex(row => row.strike === strike)
    virtual.scrollToIndex(Math.max(0, index), { align: index < 0 ? 'start' : 'center' })
    opened.current = true
    if (target) setTarget(null)
  }, [virtual, target, filtered, focus, visit, atm])

  const visible = virtual.range
  const inView = new Set(visible ? filtered.slice(visible.startIndex, visible.endIndex + 1) : [])
  const remote = rows.filter((row, i) => !inView.has(row) && (flags[i].持仓 || flags[i].挂单 || flags[i].异常))
  const cols = controlled ? 16 : 10
  const nodes: ReactNode[] = []
  let end = 0
  function gap(height: number) {
    if (height > 0) nodes.push(<tr key={'gap-' + end} aria-hidden="true">
      <td colSpan={cols} style={{ height, padding: 0, border: 0 }} />
    </tr>)
  }
  for (const item of virtual.getVirtualItems()) {
    gap(item.start - end)
    nodes.push(children(filtered[item.index], item.index, virtual.measureElement))
    end = item.end
  }
  gap(virtual.getTotalSize() - end)
  return <>
    <Box data-testid="strike-filters" sx={{ display: 'flex', flexWrap: 'wrap', px: 1, gap: 0.5, py: 0.5 }}>
      {filters.map(name => <Button key={name} size="small" disabled={name === 'ATM±10' && atm == null}
        variant={name === filter ? 'contained' : 'text'} aria-pressed={name === filter}
        onClick={() => { setFilter(name); setTarget({ strike: name === 'ATM±10' ? atm : null }) }}>
        {name}
      </Button>)}
      <Button size="small" disabled={atm == null}
        onClick={() => { setFilter('全部'); setTarget({ strike: atm }) }}>回到 ATM</Button>
      {!!remote.length && <Button size="small" color="warning" title="定位范围外的持仓、挂单或异常"
        onClick={() => { setFilter('全部'); setTarget({ strike: remote[0].strike }) }}>
        范围外关注 {remote.length} 档 · {remote[0].strike} ↗
      </Button>}
    </Box>
    <TableContainer ref={box} data-testid="panel-table-scroll"
      sx={{ maxHeight: { xs: 560, lg: 'max(260px, calc(55vh - 138px))' }, overflowAnchor: 'none',
        '& thead': { position: 'sticky', top: 0, zIndex: 3, bgcolor: '#f8fafc' },
        '& thead th:not([data-strike-column])': { position: 'static' },
        '& [data-strike-column]': { position: 'sticky', left: 0, right: 0, zIndex: 1 } }}>
      <Table size="small" stickyHeader aria-rowcount={filtered.length + 2}>
        {header}
        <TableBody onFocusCapture={event => {
          const index = event.target.closest('tr')?.dataset.index
          if (index != null) setEditing(filtered[Number(index)]?.strike ?? null)
        }} onBlur={() => setEditing(null)}>
          {nodes}
          {!filtered.length && <TableRow><TableCell colSpan={cols} align="center">没有符合条件的行权价</TableCell></TableRow>}
        </TableBody>
      </Table>
    </TableContainer>
  </>
}
