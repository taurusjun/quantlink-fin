import { defineConfig, devices } from '@playwright/test'

// The volatility desk checks are local (mocked API), so they do not need the
// external SHADOW host or the dark-theme screenshot baselines.
const baseURL = process.env.QF_WEB_URL ?? 'http://127.0.0.1:4173'
// Use an installed full browser when the pinned download is unavailable.
const launchOptions = process.env.QF_LOCAL_BROWSER === '1'
  ? { channel: 'chrome', args: ['--headless=new'] } : {}

export default defineConfig({
  testDir: './tests/visual/specs',
  testMatch: /vol-desk\.spec\.ts/,
  outputDir: './tests/visual/diffs',
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL,
    launchOptions,
    locale: 'zh-CN',
    timezoneId: 'Asia/Shanghai',
    colorScheme: 'light',
    reducedMotion: 'reduce',
  },
  webServer: process.env.QF_WEB_URL ? undefined : {
    command: 'pnpm --filter @quantlink-fin/web preview --port 4173',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: true,
    timeout: 120_000,
  },
  projects: [
    {
      name: 'weblight-1560x1080',
      use: { ...devices['Desktop Chrome'], viewport: { width: 1560, height: 1080 } },
    },
    {
      name: 'weblight-1280x900',
      use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 900 } },
    },
  ],
})
