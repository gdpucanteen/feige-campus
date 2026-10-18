/**
 * Vitest 全局 setup（小程序端）。
 *
 * 背景：小程序页面模板文本已接入 vue-i18n（@feige/i18n 实例在 app.ts 经 app.use 挂载），
 * 页面 <script setup> 里以 useI18n() 取 t()。与 apps/admin 的测试约定一致——挂载器不装真
 * i18n，统一 mock 成**恒等 t()**（键名原样返回）。因此 spec 断言已本地化字符串时按**键名**
 * 断言（如 expect(w.text()).toContain('errand.xxx.yyy')），脚本侧中文动态消息仍按中文断言。
 *
 * 用集中 setup 而非逐 spec mock：小程序有 60+ spec，逐个添加既冗长又易漏；行为与逐 spec
 * mock 完全等价（同一恒等实现），且对未接入 i18n 的存量 spec 无副作用（mock 不被使用）。
 */
import { vi } from 'vitest'

vi.mock('vue-i18n', () => ({
  useI18n: () => ({
    t: (key: string) => key,
    te: () => false,
    locale: { value: 'zh-CN' },
  }),
}))
