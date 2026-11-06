import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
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

  const submit = () => {
    if (!username.trim() || !password.trim()) {
      setError('请输入用户名和密码')
      return
    }
    setError('')
    navigate('/')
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
            期权/期货交易平台 · M0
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
            <Button variant="contained" onClick={submit} data-testid="login-submit">
              登录
            </Button>
            <Typography variant="caption" color="text.secondary">
              本地账号 + RBAC（T-013）；测试数据：test_admin / test
            </Typography>
          </Stack>
        </CardContent>
      </Card>
    </Box>
  )
}
