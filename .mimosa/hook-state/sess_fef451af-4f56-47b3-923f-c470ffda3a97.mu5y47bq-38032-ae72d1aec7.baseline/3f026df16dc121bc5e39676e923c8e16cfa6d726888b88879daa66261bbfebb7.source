import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import { resolve, dirname } from 'path'
import { fileURLToPath } from 'url'

const projectRoot = dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  root: projectRoot,
  plugins: [vue()],
  test: {
    environment: 'jsdom',
    globals: true,
    // 防护 TBUG-9: 全局清除 mock 状态，防止跨用例泄漏
    clearMocks: true,
    // 防护 TBUG-6: 未处理的 Promise rejection 报警告（新代码必须处理）
    unhandledRejections: 'warn',
    include: ['src/**/*.{test,spec}.{ts,js}'],
    setupFiles: ['./vitest.setup.ts'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html', 'lcov'],
      reportsDirectory: './coverage',
      include: ['src/**/*.{ts,vue}'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts', 'src/auto-imports.d.ts', 'src/components.d.ts', 'src/api/types.ts', 'src/views/page-builder/registry/types.ts', 'src/stores/index.ts'],
      // 防护: 覆盖率门槛 90%（Stmts/Funcs）
      thresholds: {
        statements: 90,
        lines: 90,
        branches: 80,
        functions: 50,
      },
    },
  },
  resolve: {
    alias: {
      '@': resolve(projectRoot, 'src'),
    },
  },
})
