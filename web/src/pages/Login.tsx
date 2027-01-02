import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { apiGet, clearBasicCredentials, setBasicCredentials, setOfflineDemo, clearOfflineDemo } from '../api/client'
import DeployEnvBadge, { deployEnvCopy, useDeployEnv } from '../components/DeployEnvBadge'
import {
  Alert,
  Box,
  Button,
  Chip,
  Divider,
  InputAdornment,
  Paper,
  Stack,
  TextField,
  Typography,
} from '@mui/material'
import ArrowForwardIcon from '@mui/icons-material/ArrowForward'
import BoltIcon from '@mui/icons-material/Bolt'
import LockOutlinedIcon from '@mui/icons-material/LockOutlined'
import PersonOutlineIcon from '@mui/icons-material/PersonOutline'
import ShieldOutlinedIcon from '@mui/icons-material/ShieldOutlined'
import ShowChartIcon from '@mui/icons-material/ShowChart'
import StorageIcon from '@mui/icons-material/Storage'

const FEATURES = [
  { icon: <BoltIcon fontSize="small" />, title: 'Aeron IPC', text: '微秒级热路径' },
  { icon: <ShowChartIcon fontSize="small" />, title: '期权做市', text: 'IV · Greeks · 对冲' },
  { icon: <ShieldOutlinedIcon fontSize="small" />, title: '风控与审计', text: 'RBAC · 全链路留痕' },
  { icon: <StorageIcon fontSize="small" />, title: 'ClickHouse', text: '366 天事件回溯' },
]

export default function Login() {
  const navigate = useNavigate()
  const deployEnv = useDeployEnv()
  const envCopy = deployEnvCopy(deployEnv)
  const envName = deployEnv === 'prod' ? '正式环境' : deployEnv === 'shadow' ? '测试环境' : '部署环境未知'
  useEffect(() => {
    document.title = `${envCopy.titlePrefix} 登录 · quantlink-fin`
  }, [envCopy.titlePrefix])
  const [username, setUsername] = useState(() => localStorage.getItem('qf_username') ?? '')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  const submit = async () => {
    if (!username.trim() || !password.trim()) {
      setError('请输入用户名和密码')
      return
    }
    setError('')
    setBusy(true)
    clearOfflineDemo()
    localStorage.setItem('qf_username', username.trim())
    setBasicCredentials(username.trim(), password)
    try {
      await apiGet('/api/v1/instruments')
      navigate('/')
    } catch {
      clearBasicCredentials()
      setError('控制面未启动或账号密码错误。开发时可使用「离线演示」。')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Box
      data-testid="login-page"
      sx={{
        minHeight: '100vh',
        display: 'grid',
        gridTemplateColumns: { xs: '1fr', md: '1.08fr 0.92fr' },
        bgcolor: '#0a0d12',
        color: '#e6e9ef',
        position: 'relative',
        overflow: 'hidden',
        '&::before': {
          content: '""',
          position: 'absolute',
          inset: 0,
          background:
            'radial-gradient(900px 520px at 12% 18%, rgba(245,166,35,0.16), transparent 62%),' +
            'radial-gradient(900px 600px at 92% 88%, rgba(79,195,247,0.12), transparent 60%),' +
            'linear-gradient(135deg, #0a0d12 0%, #0f141c 48%, #0b1018 100%)',
          pointerEvents: 'none',
        },
        '&::after': {
          content: '""',
          position: 'absolute',
          inset: 0,
          backgroundImage:
            'linear-gradient(rgba(255,255,255,0.035) 1px, transparent 1px),' +
            'linear-gradient(90deg, rgba(255,255,255,0.035) 1px, transparent 1px)',
          backgroundSize: '44px 44px',
          maskImage: 'radial-gradient(circle at 35% 35%, black, transparent 72%)',
          pointerEvents: 'none',
        },
      }}
    >
      <Box
        sx={{
          display: { xs: 'none', md: 'flex' },
          position: 'relative',
          zIndex: 1,
          flexDirection: 'column',
          justifyContent: 'space-between',
          px: { md: 8, lg: 10 },
          py: 7,
          borderRight: '1px solid rgba(255,255,255,0.06)',
        }}
      >
        <Stack direction="row" spacing={1.5} alignItems="center">
          <Box
            sx={{
              width: 34,
              height: 34,
              borderRadius: 1.5,
              display: 'grid',
              placeItems: 'center',
              background: 'linear-gradient(135deg, #f5a623, #b26a00)',
              color: '#0a0d12',
              fontWeight: 800,
              fontSize: 16,
              boxShadow: '0 8px 28px rgba(245,166,35,0.25)',
            }}
          >
            Q
          </Box>
          <Box>
            <Typography sx={{ fontWeight: 700, letterSpacing: 0.6, lineHeight: 1.1 }}>
              quantlink-fin
            </Typography>
            <Typography variant="caption" sx={{ color: 'rgba(230,233,239,0.55)' }}>
              FUTURES · OPTIONS · CONTROL PLANE
            </Typography>
          </Box>
        </Stack>

        <Box sx={{ maxWidth: 620 }}>
          <Chip
            size="small"
            label="SECURE TRADING ACCESS"
            sx={{
              mb: 3,
              color: '#f5a623',
              borderColor: 'rgba(245,166,35,0.35)',
              bgcolor: 'rgba(245,166,35,0.08)',
              letterSpacing: 1.2,
              fontSize: 10,
            }}
            variant="outlined"
          />
          <Typography
            component="h1"
            sx={{
              fontSize: { md: 44, lg: 52 },
              lineHeight: 1.08,
              letterSpacing: -1.2,
              fontWeight: 700,
              mb: 2.5,
            }}
          >
            期权与期货，
            <Box component="span" sx={{ color: '#f5a623' }}>
              一套控制面。
            </Box>
          </Typography>
          <Typography sx={{ color: 'rgba(230,233,239,0.62)', fontSize: 15, lineHeight: 1.8, maxWidth: 520 }}>
            从行情回放、模拟撮合到实盘 CTP，统一管理策略、风险、订单与持仓。
            热路径走 Aeron IPC + SBE，控制面与交易运行时分离。
          </Typography>

          <Box
            sx={{
              mt: 5,
              display: 'grid',
              gridTemplateColumns: 'repeat(2, minmax(0, 1fr))',
              gap: 2,
              maxWidth: 560,
            }}
          >
            {FEATURES.map((feature) => (
              <Stack
                key={feature.title}
                direction="row"
                spacing={1.5}
                sx={{
                  p: 1.5,
                  borderRadius: 2,
                  border: '1px solid rgba(255,255,255,0.06)',
                  bgcolor: 'rgba(255,255,255,0.025)',
                }}
              >
                <Box
                  sx={{
                    width: 32,
                    height: 32,
                    borderRadius: 1,
                    display: 'grid',
                    placeItems: 'center',
                    color: '#f5a623',
                    bgcolor: 'rgba(245,166,35,0.1)',
                    flexShrink: 0,
                  }}
                >
                  {feature.icon}
                </Box>
                <Box>
                  <Typography sx={{ fontSize: 13, fontWeight: 600 }}>{feature.title}</Typography>
                  <Typography variant="caption" sx={{ color: 'rgba(230,233,239,0.5)' }}>
                    {feature.text}
                  </Typography>
                </Box>
              </Stack>
            ))}
          </Box>
        </Box>

        <Stack direction="row" spacing={2} alignItems="center">
          <Typography variant="caption" sx={{ color: 'rgba(230,233,239,0.42)' }}>
            v0.1.0 · {envName} · 本地账号 + RBAC
          </Typography>
          <Divider orientation="vertical" flexItem sx={{ borderColor: 'rgba(255,255,255,0.08)' }} />
          <Typography variant="caption" sx={{ color: 'rgba(230,233,239,0.42)' }}>
            CTP · 国盛 / SIM
          </Typography>
        </Stack>
      </Box>

      <Box
        sx={{
          position: 'relative',
          zIndex: 1,
          display: 'flex',
          flexDirection: 'column',
          alignItems: 'center',
          justifyContent: 'center',
          px: { xs: 3, md: 6 },
          py: 6,
        }}
      >
        <Paper
          elevation={0}
          sx={{
            width: '100%',
            maxWidth: 420,
            p: { xs: 3, md: 4.5 },
            borderRadius: 3,
            border: '1px solid rgba(255,255,255,0.08)',
            bgcolor: 'rgba(18,23,31,0.82)',
            backdropFilter: 'blur(22px)',
            boxShadow: '0 30px 80px rgba(0,0,0,0.45)',
          }}
        >
          <Stack spacing={3}>
            <Box data-testid="login-deploy-env-box">
              <DeployEnvBadge env={deployEnv} testId="login-deploy-env" sx={{ fontSize: 13, height: 28, mb: 1.5 }} />
              {deployEnv === 'prod' && (
                <Alert severity="error" variant="outlined" data-testid="login-prod-warning" sx={{ mb: 1.5 }}>
                  正式环境：真实资金，操作前请确认环境。
                </Alert>
              )}
              {deployEnv === 'shadow' && (
                <Alert severity="info" variant="outlined" data-testid="login-shadow-warning" sx={{ mb: 1.5 }}>
                  测试环境：模拟数据，非真实资金。
                </Alert>
              )}
            </Box>
            <Box>
              <Typography variant="h5" sx={{ fontWeight: 700, letterSpacing: -0.3 }}>
                登录交易控制台
              </Typography>
              <Typography variant="body2" sx={{ mt: 0.75, color: 'rgba(230,233,239,0.55)' }}>
                使用本地账号进入{envName}
              </Typography>
            </Box>

            <Stack spacing={2}>
              <TextField
                size="small"
                label="用户名"
                value={username}
                autoComplete="username"
                onChange={(e) => setUsername(e.target.value)}
                slotProps={{
                  htmlInput: { 'data-testid': 'login-username' },
                  input: {
                    startAdornment: (
                      <InputAdornment position="start">
                        <PersonOutlineIcon sx={{ fontSize: 18, color: 'rgba(230,233,239,0.45)' }} />
                      </InputAdornment>
                    ),
                  },
                }}
              />
              <TextField
                size="small"
                label="密码"
                type="password"
                value={password}
                autoComplete="current-password"
                onChange={(e) => setPassword(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') void submit()
                }}
                slotProps={{
                  htmlInput: { 'data-testid': 'login-password' },
                  input: {
                    startAdornment: (
                      <InputAdornment position="start">
                        <LockOutlinedIcon sx={{ fontSize: 18, color: 'rgba(230,233,239,0.45)' }} />
                      </InputAdornment>
                    ),
                  },
                }}
              />
              {error && <Alert severity="error">{error}</Alert>}
              <Button
                variant="contained"
                size="large"
                disabled={busy}
                onClick={() => void submit()}
                endIcon={<ArrowForwardIcon />}
                data-testid="login-submit"
                sx={{
                  py: 1.15,
                  fontWeight: 700,
                  color: '#0a0d12',
                  background: 'linear-gradient(135deg, #ffc04d, #f5a623)',
                  '&:hover': { background: 'linear-gradient(135deg, #ffd27a, #f5a623)' },
                }}
              >
                {busy ? '正在验证…' : '进入控制台'}
              </Button>
            </Stack>

            {import.meta.env.DEV && (
              <>
                <Divider sx={{ borderColor: 'rgba(255,255,255,0.08)' }}>
                  <Typography variant="caption" sx={{ color: 'rgba(230,233,239,0.38)' }}>
                    或
                  </Typography>
                </Divider>
                <Button
                  variant="outlined"
                  size="small"
                  onClick={() => { clearBasicCredentials(); setOfflineDemo(); navigate('/') }}
                  data-testid="login-offline"
                  sx={{
                    color: 'rgba(230,233,239,0.75)',
                    borderColor: 'rgba(255,255,255,0.12)',
                    '&:hover': { borderColor: 'rgba(245,166,35,0.5)', bgcolor: 'rgba(245,166,35,0.06)' },
                  }}
                >
                  离线演示（不连控制面）
                </Button>
              </>
            )}

            <Stack direction="row" spacing={1} alignItems="center" justifyContent="center">
              <ShieldOutlinedIcon sx={{ fontSize: 15, color: 'rgba(230,233,239,0.38)' }} />
              <Typography variant="caption" sx={{ color: 'rgba(230,233,239,0.42)' }}>
                RBAC · 全链路审计 · 数据库账号
              </Typography>
            </Stack>
          </Stack>
        </Paper>

        <Typography variant="caption" sx={{ mt: 2.5, color: 'rgba(230,233,239,0.32)' }}>
          quantlink-fin · SHFE au/ag · {envName}
        </Typography>
      </Box>
    </Box>
  )
}
