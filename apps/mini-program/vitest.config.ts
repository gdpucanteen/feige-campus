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
      include: ['src/services/**/*.{ts,vue}', 'src/stores/**/*.{ts,vue}', 'src/utils/**/*.{ts,vue}', 'src/composables/**/*.{ts,vue}', 'src/components/**/*.{ts,vue}', 'src/app.ts'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts', 'src/**/*.config.ts', 'src/services/api/auth-di.ts'],
      // 防护: 覆盖率门槛 90%（Stmts/Funcs）
      thresholds: {
        statements: 90,
        lines: 90,
        branches: 85,
        functions: 90,
      },
    },
  },
  resolve: {
    alias: {
      '@': resolve(projectRoot, 'src'),
    },
  },
})
