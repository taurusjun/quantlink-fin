import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { apiGet, setBasicCredentials, clearBasicCredentials } from '../api/client'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Stack,
  TextField,
  Typography,
} from '@mui/material'

export default function Login() {
  const navigate = useNavigate()
  const [username, setUsername] = useState('test_admin')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')

  const submit = async () => {
    if (!username.trim() || !password.trim()) {
      setError('请输入用户名和密码')
      return
    }
    setError('')
    setBasicCredentials(username.trim(), password)
    try {
      await apiGet('/api/v1/instruments')
      navigate('/')
    } catch {
      clearBasicCredentials()
      setError('控制面未启动或账号密码错误。开发时可使用「离线演示」。')
    }
  }

  return (
    <Box
      data-testid="login-page"
      sx={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        bgcolor: 'background.default',
      }}
    >
      <Card variant="outlined" sx={{ width: 380 }}>
        <CardContent sx={{ p: 4 }}>
          <Typography variant="h5" sx={{ mb: 0.5 }}>
            quantlink-fin
          </Typography>
          <Typography variant="caption" color="text.secondary">
            期权/期货交易平台 · M1
          </Typography>
          <Stack spacing={2} sx={{ mt: 3 }}>
            <TextField
              size="small"
              label="用户名"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              inputProps={{ 'data-testid': 'login-username' }}
            />
            <TextField
              size="small"
              label="密码"
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              inputProps={{ 'data-testid': 'login-password' }}
            />
            {error && <Alert severity="error">{error}</Alert>}
            <Button variant="contained" onClick={() => void submit()} data-testid="login-submit">
              登录
            </Button>
            <Button variant="text" size="small" onClick={() => navigate('/')} data-testid="login-offline">
              离线演示
            </Button>
            <Typography variant="caption" color="text.secondary">
              本地账号 + RBAC（T-013）；测试数据：test_admin / test；离线演示不连控制面
            </Typography>
          </Stack>
        </CardContent>
      </Card>
    </Box>
  )
}
