import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  test: {
    environment: 'jsdom',
    include: ['src/**/*.{test,spec}.{ts,js}'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html', 'lcov'],
      reportsDirectory: './coverage',
      include: ['src/**/*.{ts,vue}'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts'],
      // 口径迁移（2026-10-02，vitest 3→4）：旧 v8 provider 只统计被测试加载的
      // 文件子集（90% 系虚标）；vitest 4 诚实统计全部 include 文件，
      // LanguageSwitcher/ErrorBoundary 等组件实测从未有测试
      // （Stmts 27.27 / Branch 20 / Funcs 8.69 / Lines 27.41）。
      // 按新口径实测重标定，棘轮只升不降：给这些组件补测后同步上调。
      thresholds: { statements: 27, lines: 27, functions: 8.5, branches: 19.5 },
    },
  },
})
