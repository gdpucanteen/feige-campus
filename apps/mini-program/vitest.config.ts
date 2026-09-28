import { defineConfig } from 'vitest/config'
import { resolve } from 'path'
import vue from '@vitejs/plugin-vue'
import { dirname } from 'path'
import { fileURLToPath } from 'url'

const projectRoot = dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  root: projectRoot,
  plugins: [vue()],
  test: {
    environment: 'jsdom',
    globals: true,
    // Keep mocks isolated between tests, matching the admin test environment.
    clearMocks: true,
    // 契约时间是带时区的 date-time，页面渲染换算到用户本地时区（formatDateTime 的既定语义）。
    // 测试进程钉在 UTC：期望值按 UTC 字符串硬编码后，在任何时区的机器（含 UTC 的 CI）上结果一致。
    env: {
      TZ: 'UTC',
    },
    include: ['src/**/*.{test,spec}.{ts,js}'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html', 'lcov'],
      reportsDirectory: './coverage',
      // V2-only: 覆盖率统计面 = src/v2（页面 + API client）+ 应用入口。
      // V1 的 services/stores/utils/composables/components 目录与按其标定的
      // 90% 门槛已随 V1 删除；V2 门槛按 2026-09-29 实测基线棘轮（只升不降）。
      include: ['src/v2/**/*.ts', 'src/v2/**/*.vue', 'src/app.ts'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts', 'src/**/*.config.ts'],
      thresholds: {
        lines: 80,
        statements: 80,
        // 2026-09-29 实测基线 58.97%（管理端 page-editor 快照功能并线后函数面扩大）。
        // 棘轮只升不降：补测拉高实测值后请同步上调这里。
        functions: 58.5,
        branches: 65,
      },
    },
  },
  resolve: {
    alias: {
      '@': resolve(projectRoot, 'src'),
    },
  },
})
