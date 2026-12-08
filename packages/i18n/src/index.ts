import { createI18n } from 'vue-i18n'
import type { I18n, LocaleMessages, VueMessageType } from 'vue-i18n'

// I18N-002: 按模块拆分 locale 文件，首次仅加载 common 模块，其余按需加载
import zhCNCommon from './locales/zh-CN/common.json'
import enUSCommon from './locales/en-US/common.json'
import zhTWCommon from './locales/zh-TW/common.json'
import jaJPCommon from './locales/ja-JP/common.json'
// 编辑器首屏只加载 page-editor 子集，admin 整包会被推迟 4.2s；而“我的页菜单编排”
// 在编辑器里可直接打开，等 admin 包会让确认框短暂显示原始 key。这里同步带上该组件
// 实际用到的 35 个词条（约 11KB 原始 JSON，4 语言合计），不把 100KB admin 包拉回首屏。
import zhCNProfileMenu from './locales/zh-CN/profile-menu.json'
import enUSProfileMenu from './locales/en-US/profile-menu.json'
import zhTWProfileMenu from './locales/zh-TW/profile-menu.json'
import jaJPProfileMenu from './locales/ja-JP/profile-menu.json'

// I18N-004: 日语翻译可能为机器翻译，标记需母语审校
// 实际 ja-JP locale 文件顶部均已添加 "@review": "needs-native-review" 标记
// 正式发布前应请日语母语者审校全部 ja-JP 翻译

export type AppLocale = 'zh-CN' | 'en-US' | 'zh-TW' | 'ja-JP';

/** 各 locale 的全部模块名列表（用于按需加载） */
const MODULE_NAMES = [
  'content', 'errand', 'user', 'trade', 'social', 'payment',
  'course', 'ai', 'validation', 'admin', 'page-editor',
]

/** 编辑器只读 pageEditor + 后台壳菜单，避免为一次首屏加载整包 100KB gzip 的 admin 词库。 */
const EDITOR_FIRST_SCREEN_MODULES = ['page-editor', 'validation', 'user']

type LocaleModule = Record<string, unknown>
type LocaleModuleLoader = () => Promise<{ default: LocaleModule }>

// Keep the eagerly loaded common bundle out of the dynamic import graph. An
// explicit map works in Vite and Webpack without ambiguous template imports.
const localeModuleLoaders: Record<AppLocale, Record<string, LocaleModuleLoader>> = {
  'zh-CN': {
    content: () => import('./locales/zh-CN/content.json'),
    errand: () => import('./locales/zh-CN/errand.json'),
    user: () => import('./locales/zh-CN/user.json'),
    trade: () => import('./locales/zh-CN/trade.json'),
    social: () => import('./locales/zh-CN/social.json'),
    payment: () => import('./locales/zh-CN/payment.json'),
    course: () => import('./locales/zh-CN/course.json'),
    ai: () => import('./locales/zh-CN/ai.json'),
    validation: () => import('./locales/zh-CN/validation.json'),
    admin: () => import('./locales/zh-CN/admin.json'),
    'page-editor': () => import('./locales/zh-CN/page-editor.json'),
  },
  'en-US': {
    content: () => import('./locales/en-US/content.json'),
    errand: () => import('./locales/en-US/errand.json'),
    user: () => import('./locales/en-US/user.json'),
    trade: () => import('./locales/en-US/trade.json'),
    social: () => import('./locales/en-US/social.json'),
    payment: () => import('./locales/en-US/payment.json'),
    course: () => import('./locales/en-US/course.json'),
    ai: () => import('./locales/en-US/ai.json'),
    validation: () => import('./locales/en-US/validation.json'),
    admin: () => import('./locales/en-US/admin.json'),
    'page-editor': () => import('./locales/en-US/page-editor.json'),
  },
  'zh-TW': {
    content: () => import('./locales/zh-TW/content.json'),
    errand: () => import('./locales/zh-TW/errand.json'),
    user: () => import('./locales/zh-TW/user.json'),
    trade: () => import('./locales/zh-TW/trade.json'),
    social: () => import('./locales/zh-TW/social.json'),
    payment: () => import('./locales/zh-TW/payment.json'),
    course: () => import('./locales/zh-TW/course.json'),
    ai: () => import('./locales/zh-TW/ai.json'),
    validation: () => import('./locales/zh-TW/validation.json'),
    admin: () => import('./locales/zh-TW/admin.json'),
    'page-editor': () => import('./locales/zh-TW/page-editor.json'),
  },
  'ja-JP': {
    content: () => import('./locales/ja-JP/content.json'),
    errand: () => import('./locales/ja-JP/errand.json'),
    user: () => import('./locales/ja-JP/user.json'),
    trade: () => import('./locales/ja-JP/trade.json'),
    social: () => import('./locales/ja-JP/social.json'),
    payment: () => import('./locales/ja-JP/payment.json'),
    course: () => import('./locales/ja-JP/course.json'),
    ai: () => import('./locales/ja-JP/ai.json'),
    validation: () => import('./locales/ja-JP/validation.json'),
    admin: () => import('./locales/ja-JP/admin.json'),
    'page-editor': () => import('./locales/ja-JP/page-editor.json'),
  },
}

/** 已加载的模块缓存（避免重复加载） */
const loadedModules = new Set<string>()

/**
 * 获取本地存储的语言 (兼容 Taro 小程序和 Web)
 */
function getStoredLocale(): string {
  // Web 环境
  if (typeof localStorage !== 'undefined') {
    return localStorage.getItem('lang') || 'zh-CN'
  }
  // Taro 小程序环境
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const Taro = require('@tarojs/taro')
    return Taro.getStorageSync('lang') || 'zh-CN'
  } catch {
    return 'zh-CN'
  }
}

/**
 * 存储语言设置
 */
export function setStoredLocale(locale: string): void {
  if (typeof localStorage !== 'undefined') {
    localStorage.setItem('lang', locale)
  }
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const Taro = require('@tarojs/taro')
    Taro.setStorageSync('lang', locale)
  } catch {
    // 非 Taro 环境, 忽略
  }
}

type LocaleTree = Record<string, unknown>

/** 把编辑器内联菜单词条同步并入首屏 messages；admin 包稍后 merge 时按同路径深度覆盖。 */
function withProfileMenu(common: LocaleTree, profile: LocaleTree): LocaleMessages<VueMessageType> {
  const admin = (common.admin ?? {}) as LocaleTree
  const v2 = (admin.v2 ?? {}) as LocaleTree
  const profileAdmin = (profile.admin ?? {}) as LocaleTree
  const profileV2 = (profileAdmin.v2 ?? {}) as LocaleTree
  const commonMessages = {
    ...((v2.common ?? {}) as LocaleTree),
    ...((profileV2.common ?? {}) as LocaleTree),
  }
  const forumMessages = {
    ...((v2.forumSettings ?? {}) as LocaleTree),
    ...((profileV2.forumSettings ?? {}) as LocaleTree),
  }
  return {
    ...common,
    admin: {
      ...admin,
      v2: { ...v2, common: commonMessages, forumSettings: forumMessages },
    },
  } as unknown as LocaleMessages<VueMessageType>
}

const i18n: I18n = createI18n({
  legacy: false,
  locale: getStoredLocale(),
  fallbackLocale: 'zh-CN',
  messages: {
    'zh-CN': withProfileMenu(zhCNCommon, zhCNProfileMenu),
    'en-US': withProfileMenu(enUSCommon, enUSProfileMenu),
    'zh-TW': withProfileMenu(zhTWCommon, zhTWProfileMenu),
    'ja-JP': withProfileMenu(jaJPCommon, jaJPProfileMenu),
  },
})

// ============ I18N-002: 按需加载 locale 模块 ============

/**
 * 动态加载指定 locale 的指定模块
 * 加载后通过 mergeLocaleMessage 合并到 i18n 实例
 */
export async function loadLocaleModule(locale: AppLocale, moduleName: string): Promise<void> {
  const cacheKey = `${locale}:${moduleName}`
  if (loadedModules.has(cacheKey)) return

  try {
    // 使用动态 import 实现按需加载（Vite/Webpack/Taro 均支持）
    const loader = localeModuleLoaders[locale][moduleName]
    if (!loader) return
    const messages = (await loader()).default
    i18n.global.mergeLocaleMessage(locale, messages)
    loadedModules.add(cacheKey)
  } catch (err) {
    console.warn(`[i18n] 加载模块失败: ${locale}/${moduleName}`, err)
    // A business chunk may 404 after a deployment or fail on a weak network.
    // Load the stable Chinese bundle so the UI never falls back to raw message keys.
    if (locale !== 'zh-CN') {
      await loadLocaleModule('zh-CN', moduleName)
    }
  }
}

/**
 * 批量加载指定 locale 的全部模块
 */
export async function loadAllModules(locale: AppLocale): Promise<void> {
  await Promise.all(MODULE_NAMES.map((m) => loadLocaleModule(locale, m)))
}

/**
 * 加载当前 locale 的全部模块（初始化时调用）
 *
 * 启动只同步加载首屏壳层真正会用到 `admin` / `validation` 两包，其余域包排到浏览器空闲；
 * 之前 10 个模块 + zh-CN fallback 共 20 个 JSON chunk 会在 `app.mount` 后立刻并发抢占带宽，
 * 把首个路由页的 JS 下载挤到后面（2026-11-29 低代码编辑器 LCP 实测 5.2–5.8s 的组成之一）。
 * 未进首屏的域包晚一点合并，页面切过去时通常已就绪；万一未就绪也只是短暂显示 key，不阻塞渲染。
 */
export async function initLocaleModules(routePath?: string): Promise<void> {
  const locale = localeRef().value as AppLocale
  const route = routePath ?? (typeof window === 'undefined'
    ? ''
    : `${window.location.pathname}${window.location.hash}`)
  // 编辑器首屏只需要 pageEditor 子树；整包 admin 词库（100KB gzip）交给下面的空闲加载。
  // 这不是“少翻几页”，而是把路由首屏的静态依赖从 101.8KB 降到约 27KB（2026-11-29 实测）。
  const isEditorRoute = /(^|\/)v2\/editor-v3(\/|\?|#|$)/.test(route)
  const firstScreenModules = isEditorRoute
    ? EDITOR_FIRST_SCREEN_MODULES
    : ['admin', 'validation', 'user']
  await Promise.all(firstScreenModules.map((m) => loadLocaleModule(locale, m)))
  // 同时加载 fallback locale 的首屏模块
  if (locale !== 'zh-CN') {
    await Promise.all(firstScreenModules.map((m) => loadLocaleModule('zh-CN', m)))
  }

  const restModules = MODULE_NAMES.filter((m) => !firstScreenModules.includes(m))
  // 编辑器首屏已用 page-editor 子集；整包 admin 即使排到 load 后 1.2s，仍会在编辑器路由
  // 执行后抢带宽（实测 admin 102KB 于 3.15s 开始、4.1s 结束，正好压住 LCP）。编辑器路由下
  // 把 admin 再推迟 3s，先把首屏传输压到 500KB 内；用户若切去别的后台页，通常已加载完。
  const deferredModules = isEditorRoute && restModules.includes('admin') ? ['admin'] : []
  const immediateModules = restModules.filter((m) => !deferredModules.includes(m))
  const loadModules = (modules: string[]) => {
    void Promise.all(modules.map((m) => loadLocaleModule(locale, m)))
    if (locale !== 'zh-CN') {
      void Promise.all(modules.map((m) => loadLocaleModule('zh-CN', m)))
    }
  }
  const loadRest = () => loadModules(immediateModules)
  const loadDeferred = () => loadModules(deferredModules)
  // 等首屏资源 load 完再排其余域包，避免与首个路由 chunk 抢 1.6Mbps 带宽；
  // 延后 1.2s 是给 LCP 候选留出绘制窗口，不是靠 requestIdleCallback（空闲回调在网络未完成时也会触发）。
  if (typeof window === 'undefined') {
    loadRest()
    return
  }
  const start = () => {
    setTimeout(loadRest, 1200)
    if (deferredModules.length) setTimeout(loadDeferred, 4200)
  }
  if (document.readyState === 'complete') {
    start()
  } else {
    window.addEventListener('load', start, { once: true })
  }
}

/** V2 当前没有语言偏好写入接口；保留异步兼容钩子但不发起网络请求。 */
export async function syncLocaleToBackend(_locale: string): Promise<void> {
  return Promise.resolve()
}

/**
 * 组合式模式（legacy:false）下 global.locale 是响应式引用，
 * 但 I18n 基础类型将其标为 string | WritableComputedRef 联合，此处安全收窄。
 */
function localeRef(): { value: string } {
  return i18n.global.locale as unknown as { value: string }
}

/**
 * 获取当前语言标签
 */
export function getCurrentLocale(): string {
  return localeRef().value
}

/**
 * 获取当前语言显示名
 */
export function getCurrentLocaleLabel(): string {
  const locale = localeRef().value
  const labels: Record<string, string> = {
    'zh-CN': '简体中文',
    'en-US': 'English',
    'zh-TW': '繁體中文',
    'ja-JP': '日本語',
  }
  return labels[locale] || '简体中文'
}

/**
 * 切换语言
 * V2 未提供语言偏好接口，当前仅在客户端本地保存。
 */
export async function changeLocale(locale: AppLocale): Promise<void> {
  localeRef().value = locale
  setStoredLocale(locale)
  // I18N-002: 按需加载该 locale 的全部模块
  await loadAllModules(locale)
}

/**
 * 支持的语言列表
 * I18N-004: 日语标记为需母语审校
 */
export const supportedLocales: Array<{ value: AppLocale; label: string; needsReview?: boolean }> = [
  { value: 'zh-CN', label: '简体中文' },
  { value: 'en-US', label: 'English' },
  { value: 'zh-TW', label: '繁體中文' },
  // I18N-004: 日语翻译可能为机器翻译，标记 needsReview 提示需母语审校
  { value: 'ja-JP', label: '日本語', needsReview: true },
]

export default i18n
