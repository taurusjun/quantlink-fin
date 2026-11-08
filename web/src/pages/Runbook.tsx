import { Alert, Box, Card, CardContent, Divider, Stack, Typography } from '@mui/material'

const SECTIONS = [
  {
    id: 'latency',
    title: 'latency-p99-ms',
    steps: [
      '查看 Monitoring 的 p99、控制面 lag 和 Aeron 队列。',
      '若持续高于阈值，暂停新开仓，保留撤单/平仓通道。',
      '检查 runner CPU、GC、控制面 HTTP 延迟和网络。',
      '恢复后观察至少 2 个采样周期再恢复 OPEN。',
    ],
  },
  {
    id: 'queue',
    title: 'queue-depth',
    steps: [
      '确认 Runner 消费线程存活，Aeron subscription 有 image。',
      '持续增长时停止策略，优先执行 cancel-all。',
      '检查是否出现背压或阻塞 IO。',
    ],
  },
  {
    id: 'funds',
    title: 'available-funds',
    steps: [
      '核对 accounts.available、margin 与 CTP 资金。',
      '资金不足时只允许减仓和撤单，禁止 OPEN。',
      '确认手续费/保证金刷新是否刚完成。',
    ],
  },
  {
    id: 'tick',
    title: 'gateway-last-tick-age-ms',
    steps: [
      '检查行情源、Aeron 订阅和 CTP 前置连接。',
      '行情过期时 OPEN 必须 fail-closed。',
      '恢复后确认 marketFresh=true 再恢复交易。',
    ],
  },
  {
    id: 'backpressure',
    title: 'aeron-backpressure',
    steps: [
      '检查 order publication 是否 connected。',
      '断线重连后先撤销本地工作订单。',
      '持续背压时停止策略并检查 media driver。',
    ],
  },
]

export default function Runbook() {
  return (
    <Stack spacing={2} data-testid="runbook-page">
      <Box>
        <Typography variant="h5">系统告警 Runbook</Typography>
        <Typography variant="caption" color="text.secondary">
          系统告警处置步骤；页面内可直达对应章节。
        </Typography>
      </Box>
      <Alert severity="info">
        交易动作仍受本地风控和交易日历约束。处置时优先降风险：撤单、减仓、停止策略。
      </Alert>
      {SECTIONS.map((section) => (
        <Card key={section.id} variant="outlined" id={section.id} sx={{ scrollMarginTop: 80 }}>
          <CardContent>
            <Typography variant="h6">{section.title}</Typography>
            <Divider sx={{ my: 1 }} />
            <Stack component="ol" spacing={0.75} sx={{ pl: 2 }}>
              {section.steps.map((step) => (
                <Typography component="li" variant="body2" key={step}>{step}</Typography>
              ))}
            </Stack>
          </CardContent>
        </Card>
      ))}
    </Stack>
  )
}
