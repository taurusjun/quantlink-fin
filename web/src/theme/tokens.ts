/** Shared semantic tokens; do not hard-code one-off trading colours. */
export const tokens = {
  buy: '#26a69a',
  sell: '#ef5350',
  up: '#26a69a',
  down: '#ef5350',
  neutral: '#9aa4b2',
  sideBuy: '#4fc3f7',
  sideSell: '#ffb74d',
  warning: '#ffb74d',
  danger: '#ef5350',
  spacing: (n: number) => `${n * 4}px`,
  radius: { card: 6, chip: 4 },
} as const
