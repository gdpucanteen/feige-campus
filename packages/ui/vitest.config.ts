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
      // 2026-10-13 补测：为 5 个组件补齐行为测试（components.spec.ts，40 用例），
      // 实测 Stmts/Lines/Funcs 100%、Branch 93.33%。棘轮按新口径上调（只升不降）。
      //
      // 剩余 6.67% 分支为**不可达的防御性回退**（逐条经 template/运行环境核对）：
      //   - LanguageSwitcher L84  `found ? found.label : '简体中文'` 的 false 侧
      //     （current 只可能取 locales 中的值，find 恒命中）；
      //   - LanguageSwitcher L94  `map[loc.value] || loc.label` 的 false 侧
      //     （4 个 locale 在 map 中全部登记）；
      //   - LanguageSwitcher L116 `!target.closest('.lang-dropdown')` 的 false 侧
      //     （`.lang-dropdown` 自带 @click.stop，内部点击不会到达 document 监听）；
      //   - LanguageSwitcher L124 `typeof localStorage !== 'undefined'` 的 false 侧
      //     （jsdom/浏览器环境恒有 localStorage）。
      // 不通过造桩或改断言"凑"这些分支。
      thresholds: { statements: 100, lines: 100, functions: 100, branches: 93 },
    },
  },
})
