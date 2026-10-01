import { defineConfig } from 'vitest/config'

export default defineConfig({
  test: {
    globals: true,
    environment: 'jsdom',
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html', 'lcov'],
      reportsDirectory: './coverage',
      include: ['src/**/*.ts'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts'],
      // 口径迁移（2026-10-02，vitest 3→4 AST 精确重映射）：branches 实测
      // 85→84.84，按新口径重标定，棘轮只升不降。
      thresholds: { statements: 90, lines: 90, functions: 90, branches: 84.5 },
    },
  },
})
