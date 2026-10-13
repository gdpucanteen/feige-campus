/**
 * Vitest 测试环境初始化
 * 确保 sessionStorage/localStorage 在 jsdom 环境下可用
 */

import { config } from '@vue/test-utils'
import i18n from '@feige/i18n'
import { testI18nPlugin } from './src/test/test-i18n'
import zhCNAdmin from '../../packages/i18n/src/locales/zh-CN/admin.json'
import enUSAdmin from '../../packages/i18n/src/locales/en-US/admin.json'
import jaJPAdmin from '../../packages/i18n/src/locales/ja-JP/admin.json'
import zhTWAdmin from '../../packages/i18n/src/locales/zh-TW/admin.json'

// 加载真实 locale 语料进 i18n 单例：shared/format.ts 与 shared/errors.ts 不在 Vue setup 里，
// 用的是 `i18n.global.t`。单例默认只预载 common 模块，admin.* 取不到值时会**原样返回键路径**
// 且不做插值——那会让两类用例退化成摆设：
//   ① 断言渲染文本的用例（"已封禁"/"版本不一致"）全部落空；
//   ② 映射表把某个枚举指错键（指到另一条已存在的键）时，断言键名的用例照样绿，UI 却显示错文案。
// 合并真实 admin 模块后，t() 与生产同一条代码路径（含插值），断言钉在最终文本上。
// 每个测试文件独享模块注册表，合并不跨文件泄漏。
i18n.global.mergeLocaleMessage('zh-CN', zhCNAdmin)
i18n.global.mergeLocaleMessage('en-US', enUSAdmin)
i18n.global.mergeLocaleMessage('ja-JP', jaJPAdmin)
i18n.global.mergeLocaleMessage('zh-TW', zhTWAdmin)

// 组件侧的默认 i18n：`mount(Comp)` 不带 global 配置时也要能拿到真译文
// （此前靠每个 spec 各自 vi.mock('vue-i18n') 给恒等假件，已统一去掉）。
config.global.plugins = [testI18nPlugin]

// 如果 jsdom 未正确提供 sessionStorage/localStorage，提供 polyfill
function createMemoryStorage(): Storage {
  const store: Record<string, string> = {}
  return {
    getItem: (key: string) => store[key] ?? null,
    setItem: (key: string, val: string) => { store[key] = val },
    removeItem: (key: string) => { delete store[key] },
    clear: () => { Object.keys(store).forEach(k => delete store[k]) },
    key: (index: number) => Object.keys(store)[index] ?? null,
    get length() { return Object.keys(store).length },
  } as Storage
}

Object.defineProperty(globalThis, 'sessionStorage', {
  configurable: true,
  writable: true,
  value: createMemoryStorage(),
})

Object.defineProperty(globalThis, 'localStorage', {
  configurable: true,
  writable: true,
  value: createMemoryStorage(),
})

// Polyfill ResizeObserver for jsdom (echarts / element-plus 组件在测试环境会探测它)
if (typeof globalThis.ResizeObserver === 'undefined') {
  globalThis.ResizeObserver = class ResizeObserver {
    observe(): void { void 0 }
    unobserve(): void { void 0 }
    disconnect(): void { void 0 }
  }
}
