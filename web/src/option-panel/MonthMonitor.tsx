import { memo, useState } from 'react'
import { Link } from 'react-router-dom'
import { useMarketEvent } from '../hooks/useMarketData'
import { useMonths, useSecondClock } from './useOptionPanel'
import { isLegControlEvent, type ChainPnl, type DeskOrder } from './legControls'
import { PANEL_LIVE_TTL_MS } from './types'
import './desk.css'

type Summary = { pnl: ChainPnl[]; time: number }
const quoteLabels = { EMPTY: '无合约', ACTIVE: '可报价', CLOSE_ONLY: '仅平', BLOCKED: '暂停开仓' }
const labels: Record<string, string> = {
  CANCEL_REQUESTED: '撤单中', REJECTED: '拒单', CANCEL_FAILED: '撤单失败',
  ACK_TIMEOUT: '确认超时', NEW: '新建', SENT: '已发送', PARTIAL: '部分成交', OPEN: '在场',
}

export const MonthMonitor = memo(function MonthMonitor({ selected, strategy, orders, initial }: {
  selected: string; strategy: string | null; orders?: DeskOrder[]; initial?: import('./legControls').LegControlState | null
}) {
  const { chains, error } = useMonths()
  const now = useSecondClock()
  const [reports, setReports] = useState<Record<string, Summary>>({})
  useMarketEvent(event => {
    if (!isLegControlEvent(event)) return
    const summary = { pnl: event.pnl, time: Date.now() }
    setReports(old => ({ ...old, [event.strategyId]: summary }))
  })
  const latest = initial && !reports[initial.strategyId]
    ? { ...reports, [initial.strategyId]: { pnl: initial.pnl, time: Date.parse(initial.reportedAt ?? '') } }
    : reports
  return <aside className="month-monitor">
    <strong>月份监控</strong>
    {error && <p>{error}</p>}
    <table><thead><tr><th>品种月份</th><th>报价腿</th><th>行情龄</th></tr></thead>
      <tbody>{chains.flatMap(row => {
        const id = row.chain_id
        const age = Math.max(0, now - Date.parse(row.received_at)) + row.ageMs
        const matches = Object.entries(latest).filter(([, report]) => report.pnl.some(item => item.chainId === id))
        return (matches.length ? matches.map(([key]) => key) : ['']).map(key => {
          const report = latest[key]
          const data = report?.pnl.find(item => item.chainId === id)
          const fresh = data && now - report.time < 15000
          const stale = age > PANEL_LIVE_TTL_MS
          return <tr key={id + '/' + key} className={selected === id && (!key || key === strategy) ? 'current' : ''}>
            <td><Link to={'/option-panel/' + encodeURIComponent(id) + (key ? '?strategy=' + encodeURIComponent(key) : '')}>
              {id}<small>{data?.accountId} {key}</small></Link></td>
            <td>{fresh && data.legCount != null ? <>{data.quoting}/{data.legCount}<br /><small>{quoteLabels[data.quoteState]}</small></> : '—'}</td>
            <td className={stale ? 'late' : ''}>{stale ? '过期' : (age / 1000).toFixed(1) + 's'}</td>
          </tr>
        })
      })}</tbody>
    </table>
    <strong>委托回执 · {strategy ?? selected}</strong>
    {!orders?.length && <p>暂无在场委托或近期异常</p>}
    {orders?.map(order => <div key={order.order_key} className="receipt">
      {order.instrument_id} · {order.side} {order.price}
      <div className={order.error_msg ? 'late' : ''}>{labels[order.status] ?? order.status} {order.error_msg}</div>
    </div>)}
  </aside>
})
