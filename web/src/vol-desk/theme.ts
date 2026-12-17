import { createTheme, type Theme } from '@mui/material/styles'

/**
 * Palette of the volatility desk. The desk follows its own interface draft
 * (navy header, light canvas); the rest of the application keeps the dark theme.
 */
export const deskPalette = {
  navy: '#14233a',
  canvas: '#f3f5f9',
  card: '#ffffff',
  border: '#e2e7ef',
  text: '#16213a',
  textSecondary: '#5d6b80',
  primary: '#1f5fc4',
  primaryDark: '#184ea3',
  primarySoft: '#eaf1fd',
  buy: '#2e9e6b',
  buySoft: '#e3f4ea',
  sell: '#d64545',
  sellSoft: '#fbeaea',
  ask: '#e08a1e',
  warn: '#b7791f',
  warnSoft: '#fdf3e1',
  model: '#8a94a6',
  /** The fitted surface; teal so it reads as neither a bid nor an ask. */
  curve: '#0f766e',
  /** The EMA centre and its band; violet, apart from the curve and both book sides. */
  center: '#7c3aed',
} as const

export function buildDeskTheme(): Theme {
  return createTheme({
    palette: {
      mode: 'light',
      primary: { main: deskPalette.primary, dark: deskPalette.primaryDark },
      secondary: { main: deskPalette.textSecondary },
      success: { main: deskPalette.buy },
      error: { main: deskPalette.sell },
      warning: { main: deskPalette.warn },
      background: { default: deskPalette.canvas, paper: deskPalette.card },
      text: { primary: deskPalette.text, secondary: deskPalette.textSecondary },
      divider: deskPalette.border,
    },
    shape: { borderRadius: 10 },
    typography: {
      fontFamily: [
        'Inter', 'Roboto', '-apple-system', 'BlinkMacSystemFont',
        'PingFang SC', 'Microsoft YaHei', 'sans-serif',
      ].join(','),
      fontSize: 14,
      h4: { fontWeight: 700, fontSize: 34, letterSpacing: -0.3 },
      h5: { fontWeight: 700, fontSize: 26 },
      h6: { fontWeight: 700, fontSize: 19 },
      subtitle1: { fontWeight: 600, fontSize: 16 },
      subtitle2: { fontWeight: 600, fontSize: 14 },
      button: { textTransform: 'none', fontWeight: 600 },
    },
    components: {
      MuiCssBaseline: {
        styleOverrides: {
          body: { fontVariantNumeric: 'tabular-nums' },
          ':focus-visible': { outline: `2px solid ${deskPalette.primary}`, outlineOffset: 2 },
        },
      },
      MuiPaper: { styleOverrides: { root: { backgroundImage: 'none' } } },
      MuiTableCell: {
        styleOverrides: {
          root: { padding: '9px 12px', fontSize: 14, borderBottom: `1px solid ${deskPalette.border}` },
          head: { fontWeight: 600, color: deskPalette.textSecondary, fontSize: 14 },
        },
      },
      MuiChip: { styleOverrides: { root: { fontWeight: 600 } } },
      MuiButtonBase: {
        styleOverrides: {
          root: {
            '&:focus-visible': {
              outline: `2px solid ${deskPalette.primary}`, outlineOffset: 2,
            },
          },
        },
      },
      MuiTooltip: {
        styleOverrides: {
          tooltip: { backgroundColor: deskPalette.navy, fontSize: 12 },
        },
      },
    },
  })
}
