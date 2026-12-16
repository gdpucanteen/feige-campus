import { defineConfig, devices } from '@playwright/test'

/**
 * Playwright E2E Test Configuration
 * 
 * 策略:
 * 1. 使用 dev server (vite preview) 作为测试目标
 * 2. Chromium 优先，CI 环境仅跑 Chromium
 * 3. 失败时自动截图 + 录制视频
 */
export default defineConfig({
  testDir: './e2e',
  globalSetup: './e2e/global-setup.ts',
  // 浏览器验收用例会跨多个真实页面与角色上下文，给单测 60s；仍保留 CI 的 2 次重试。
  timeout: 60_000,
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 2 : 0,
  workers: process.env.CI ? 1 : undefined,
  reporter: process.env.CI
    ? [['github'], ['html', { open: 'never' }]]
    : 'html',

  use: {
    baseURL: 'http://localhost:3100',
    trace: 'on-first-retry',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
    locale: 'zh-CN',
    // PM10：Playwright 的键名是 timezoneId（没有 use.timezone）；此前写错键时区不生效。
    timezoneId: 'Asia/Shanghai',
  },

  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] },
    },
  ],

  // 启动 vite preview 作为测试服务器
  webServer: {
    command: 'npm run preview',
    url: 'http://localhost:3100',
    reuseExistingServer: !process.env.CI,
    timeout: 60_000,
  },
})
