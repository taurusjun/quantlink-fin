import { createTheme, type Theme } from '@mui/material/styles'

export type ThemeMode = 'dark' | 'light'

export function buildTheme(mode: ThemeMode): Theme {
  const dark = mode === 'dark'
  return createTheme({
    palette: {
      mode,
      primary: { main: dark ? '#f5a623' : '#b26a00' },
      secondary: { main: '#4fc3f7' },
      success: { main: '#26a69a' },
      error: { main: '#ef5350' },
      warning: { main: '#ffb74d' },
      background: {
        default: dark ? '#0f1218' : '#f5f7fa',
        paper: dark ? '#161b24' : '#ffffff',
      },
      text: {
        primary: dark ? '#e6e9ef' : '#1b2430',
        secondary: dark ? '#9aa4b2' : '#5b6675',
      },
      divider: dark ? 'rgba(255,255,255,0.08)' : 'rgba(0,0,0,0.08)',
    },
    shape: { borderRadius: 6 },
    typography: {
      fontFamily: [
        'Inter',
        'Roboto',
        '-apple-system',
        'BlinkMacSystemFont',
        'PingFang SC',
        'Microsoft YaHei',
        'sans-serif',
      ].join(','),
      fontSize: 13,
      h5: { fontWeight: 600 },
      h6: { fontWeight: 600 },
    },
    components: {
      MuiCssBaseline: {
        styleOverrides: {
          body: { margin: 0, fontVariantNumeric: 'tabular-nums' },
          '.qf-num': { fontVariantNumeric: 'tabular-nums' },
          '*::-webkit-scrollbar': { width: 8, height: 8 },
          '*::-webkit-scrollbar-thumb': {
            background: dark ? '#2a3240' : '#c7ced8',
            borderRadius: 4,
          },
        },
      },
      MuiPaper: {
        styleOverrides: {
          root: { backgroundImage: 'none' },
        },
      },
      MuiTableCell: {
        styleOverrides: {
          root: { padding: '6px 10px', fontSize: 12 },
          head: { fontWeight: 600, color: dark ? '#9aa4b2' : '#5b6675' },
        },
      },
    },
  })
}
