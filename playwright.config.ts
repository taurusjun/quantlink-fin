import { defineConfig, devices } from '@playwright/test'

// Visual regression can run against the deployed SHADOW host instead of a
// local vite preview: QF_WEB_URL=https://... npx playwright test
const externalBaseURL = process.env.QF_WEB_URL
const baseURL = externalBaseURL ?? 'http://127.0.0.1:4173'
const basicAuth = Buffer.from(
  `${process.env.QF_CONTROL_USER ?? 'test_admin'}:${process.env.QF_CONTROL_PASSWORD ?? 'test'}`,
).toString('base64')

export default defineConfig({
  testDir: './tests/visual/specs',
  outputDir: './tests/visual/diffs',
  fullyParallel: false,
  forbidOnly: !!process.env.CI,
  retries: 0,
  workers: 1,
  reporter: [['list'], ['html', { outputFolder: 'tests/visual/report', open: 'never' }]],
  snapshotPathTemplate: '{testDir}/../baselines/{projectName}/{arg}{ext}',
  expect: {
    toHaveScreenshot: {
      animations: 'disabled',
      caret: 'hide',
      maxDiffPixelRatio: 0.001,
    },
  },
  use: {
    baseURL,
    ignoreHTTPSErrors: true,
    storageState: {
      cookies: [],
      origins: [
        {
          origin: baseURL,
          localStorage: [{ name: 'qf_basic_auth', value: basicAuth }],
        },
      ],
    },
    locale: 'zh-CN',
    timezoneId: 'Asia/Shanghai',
    colorScheme: 'dark',
    reducedMotion: 'reduce',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  webServer: externalBaseURL ? undefined : {
    command: 'pnpm --filter @quantlink-fin/web preview --port 4173',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: true,
    timeout: 120_000,
  },
  projects: [
    {
      name: 'web-dark-1920x1080',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 1920, height: 1080 },
      },
    },
    {
      name: 'web-dark-1440x900',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 1440, height: 900 },
      },
    },
    {
      name: 'web-dark-1280x800',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 1280, height: 800 },
      },
    },
    {
      name: 'web-dark-900x900',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 900, height: 900 },
      },
    },
  ],
})
