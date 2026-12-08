import { defineConfig } from 'vitest/config'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const projectRoot = dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  cacheDir: resolve(projectRoot, 'node_modules/.vitest-cache'),
  test: {
    fsModuleCachePath: resolve(projectRoot, 'node_modules/.vitest-cache'),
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
      // 2026-10-15 补齐边界用例（set 覆盖已存在键、btoa 抛错降级回退、
      // buildUrlParams 的 null/空对象/无入参三分支）后实测：
      // statements 98.52 / lines 98.21 / funcs 100 / branches 96.96。
      // 唯一未覆盖是 LruCache 淘汰循环里 firstKey===undefined 的 else break：
      // while 条件（size>50）已保证 map 非空，该分支不可达，属防御性死代码。
      // 门槛按实测下调 0.5 个点钉住，防回退但不为不可达分支造假。
      thresholds: { statements: 98, lines: 98, functions: 100, branches: 96 },
    },
  },
})
