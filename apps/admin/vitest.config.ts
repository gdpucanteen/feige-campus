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
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts', 'src/auto-imports.d.ts', 'src/components.d.ts', 'src/stores/index.ts'],
      // 防护: 覆盖率门槛棘轮只升不降。
      // 口径迁移（2026-10-02，B2 工具链升级）：vitest 3→4 的 v8 provider 改用
      // AST 精确重映射，同一代码树/同一批 525 个测试的实测从 91.22% 落到
      // 75.38%（旧口径虚高，新口径更严格）。门槛按新口径实测重标定：
      // Stmts 75.38 / Lines 81.89 / Branch 68.82 / Funcs 63（对照实验证据
      // 见 docs/dependency-stack-upgrade-plan-2026-10-02.md 执行台账）。
      // 棘轮自新口径起只升不降：补测拉高实测值后请同步上调。
      thresholds: {
        statements: 75,
        lines: 81.5,
        branches: 68.5,
        functions: 62.5,
      },
    },
  },
  resolve: {
    alias: {
      '@': resolve(projectRoot, 'src'),
    },
  },
})
