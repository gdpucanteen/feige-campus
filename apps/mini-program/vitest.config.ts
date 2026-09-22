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
    include: ['src/**/*.{test,spec}.{ts,js}'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html', 'lcov'],
      reportsDirectory: './coverage',
      // V2-only: 覆盖率统计面 = src/v2（页面 + API client）+ 应用入口。
      // V1 的 services/stores/utils/composables/components 目录与按其标定的
      // 90% 门槛已随 V1 删除；V2 门槛待用例补齐后重新标定。
      include: ['src/v2/**/*.ts', 'src/v2/**/*.vue', 'src/app.ts'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts', 'src/**/*.config.ts'],
    },
  },
  resolve: {
    alias: {
      '@': resolve(projectRoot, 'src'),
    },
  },
})
