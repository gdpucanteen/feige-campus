/**
 * 小程序 i18n 运行时（R-12 第一批：框架接入 + 6 个高频页迁移）。
 *
 * 数据源：`packages/i18n/src/locales/<lang>/mini.json`（四语言键必须逐一对齐，
 * 由 `i18n.spec.ts` 从源码用法反向校验；zh-CN 为源语言，ja-JP 本批为英文占位、待母语审校）。
 *
 * 为什么不用 vue-i18n：apps/mini-program 未声明该依赖（本任务写范围不允许改 package.json）。
 * 这里用最小响应式实现，行为约定与 admin 的 `useI18n()` 对齐：
 *  - `locale` 是 Vue ref；模板里调用 `t()` 时收集依赖，`setLocale()` 后**已挂载页面即时重渲染**；
 *  - `t(key, params)`：点路径取值 + `{param}` 插值；缺键回退 zh-CN；再缺则原样返回 key
 *    （绝不返回空串——那样界面上会变成"悄悄消失的文案"）；
 *  - `initMiniI18n()` 在应用入口调用一次：本地存储 → 系统语言 → zh-CN。
 */
import { reactive, ref } from 'vue'
import { STATIC_PACKS, loadPack } from './packs'

export type MiniLocale = 'zh-CN' | 'en-US' | 'zh-TW' | 'ja-JP'

export const MINI_LOCALES: readonly MiniLocale[] = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP']

type MessageTree = Record<string, unknown>

/** JSON 默认导入在不同打包器下可能包一层 `default`（测试环境实测）——统一取到根对象。 */
function rootOf(mod: unknown): MessageTree {
  const record = mod as Record<string, unknown>
  const root = (record?.mini ? record : (record?.default as Record<string, unknown> | undefined) ?? record)
  return (root?.mini as MessageTree | undefined) ?? {}
}

/**
 * 已装载的语言包。`reactive` 是必需的：H5 端非中文语言包按需加载完成后再写入，
 * 依赖 `t()` 的模板必须能感知到"这次真的有文案了"。
 */
const MESSAGES = reactive<Partial<Record<MiniLocale, MessageTree>>>({})

for (const key of MINI_LOCALES) {
  const mod = STATIC_PACKS[key]
  if (mod) MESSAGES[key] = rootOf(mod)
}

/** 缺包就按需补一次；失败保持 zh-CN 回退（委派给 t() 的缺键回退，不阻断界面）。 */
function ensurePack(target: MiniLocale): void {
  if (MESSAGES[target]) return
  void loadPack(target)
    .then((mod) => {
      if (mod && !MESSAGES[target]) MESSAGES[target] = rootOf(mod)
    })
    .catch(() => {
      // 按需包拉取失败：继续用 zh-CN 文案，语言选项仍可切回中文
    })
}

/** 供键校验测试读取（只读视图；运行时唯一入口是 t()/setLocale()）。 */
export const MINI_MESSAGES: Readonly<Partial<Record<MiniLocale, MessageTree>>> = MESSAGES

const STORAGE_KEY = 'feige.mini.locale'

/**
 * 平台运行时访问（**不静态 import `@tarojs/taro`**）：i18n 模块被几乎所有页面/组件引用，
 * 若静态引入 Taro 运行时，纯组件单测（不 mock Taro）会在导入期触发 Taro 编译期全局
 * （ENABLE_INNER_HTML 等）而失败。这里只通过运行时全局访问：
 *  - weapp：全局 `wx.*`（Taro 在 weapp 上直通微信 API）；
 *  - H5：`window.localStorage` / `navigator.language`（Taro H5 存储同样落在 localStorage）；
 *  - 其他宿主如显式注入全局 `Taro` 也兼容。
 */
type TaroLike = {
  getStorageSync?: (key: string) => unknown
  setStorageSync?: (key: string, value: string) => void
  getSystemInfoSync?: () => { language?: string }
}

function runtimeHost(): TaroLike | null {
  const injected = (globalThis as { Taro?: TaroLike }).Taro
  if (injected) return injected
  return (globalThis as { wx?: TaroLike }).wx ?? null
}

function readStored(key: string): string | null {
  try {
    const stored = runtimeHost()?.getStorageSync?.(key)
    if (typeof stored === 'string') return stored
    if (typeof window !== 'undefined' && window.localStorage) return window.localStorage.getItem(key)
  } catch {
    // 存储不可用按"没存过"处理，不阻断启动
  }
  return null
}

function writeStored(key: string, value: string): void {
  try {
    const host = runtimeHost()
    if (host?.setStorageSync) {
      host.setStorageSync(key, value)
      return
    }
    if (typeof window !== 'undefined' && window.localStorage) window.localStorage.setItem(key, value)
  } catch {
    // 存储写入失败不阻断本次切换（仅丢失"下次启动沿用"）
  }
}

function readSystemLanguage(): string | undefined {
  try {
    // 宿主运行时（weapp 的 wx / 注入的 Taro）语言优先；H5 浏览器语言次之。
    const language = runtimeHost()?.getSystemInfoSync?.()?.language
    if (language) return language
    // 单测环境（vitest）没有真实宿主语言，也不该被 jsdom 的 navigator.language（en-US）带偏：
    // 统一回落到默认 zh-CN，页面级中文断言才能测"迁移前后逐字一致"。
    if (typeof process !== 'undefined' && process.env?.NODE_ENV === 'test') return undefined
    if (typeof navigator !== 'undefined') return navigator.language
  } catch {
    // 系统语言拿不到就交给默认 zh-CN
  }
  return undefined
}

/** 归一化外部语言标签（系统语言/本地存储）到受支持的四语言；不认识返回 null。 */
export function normalizeMiniLocale(raw: string | null | undefined): MiniLocale | null {
  if (!raw) return null
  const value = raw.toLowerCase().replace('_', '-')
  if (value.startsWith('zh')) {
    return /hant|tw|hk|mo/.test(value) ? 'zh-TW' : 'zh-CN'
  }
  if (value.startsWith('en')) return 'en-US'
  if (value.startsWith('ja')) return 'ja-JP'
  return null
}

function readSavedLocale(): MiniLocale | null {
  return normalizeMiniLocale(readStored(STORAGE_KEY))
}

function readSystemLocale(): MiniLocale | null {
  return normalizeMiniLocale(readSystemLanguage())
}

/** 当前语言（响应式；模板中调用 t() 即建立依赖）。 */
export const locale = ref<MiniLocale>(readSavedLocale() ?? readSystemLocale() ?? 'zh-CN')

// H5 下若启动语言不是中文，先补包；补完前界面走 zh-CN 回退，不会出现 key。
ensurePack(locale.value)

function lookup(tree: MessageTree, key: string): string | undefined {
  let cursor: unknown = tree
  for (const part of key.split('.')) {
    if (typeof cursor !== 'object' || cursor === null) return undefined
    cursor = (cursor as Record<string, unknown>)[part]
  }
  return typeof cursor === 'string' ? cursor : undefined
}

/**
 * 取文案：`t('wallet.title')` → "钱包"；带插值 `t('wallet.hint.topupSuccess', { amount: '¥12.00' })`。
 * 缺键回退 zh-CN，再缺返回 key 本身（可见、可 grep、可被键校验测试抓到）。
 */
export function t(key: string, params?: Record<string, string | number>): string {
  // 源码里的 key 一律带 `mini.` 命名空间前缀（与语言包文件根同名）；查找时剥掉根键。
  const localKey = key.startsWith('mini.') ? key.slice('mini.'.length) : key
  const tree = MESSAGES[locale.value]
  const text = lookup(tree ?? {}, localKey) ?? lookup(MESSAGES['zh-CN'] ?? {}, localKey) ?? key
  if (!params) return text
  return text.replace(/\{(\w+)\}/g, (matched, name: string) => (
    params[name] === undefined ? matched : String(params[name])
  ))
}

/** 切换语言并持久化；返回是否接受（未知语言原样忽略，不写坏存储）。 */
export function setLocale(next: MiniLocale): boolean {
  if (!MINI_LOCALES.includes(next)) return false
  locale.value = next
  writeStored(STORAGE_KEY, next)
  // H5：切到非中文时按需补包（weapp 早已全量静态，ensurePack 是空操作）。
  ensurePack(next)
  return true
}

/** 应用入口调一次：恢复上次选择/跟随系统。返回最终生效语言。 */
export function initMiniI18n(): MiniLocale {
  locale.value = readSavedLocale() ?? readSystemLocale() ?? 'zh-CN'
  ensurePack(locale.value)
  return locale.value
}

/** 页面/组件统一入口（与 admin 的 useI18n() 用法同形：`const { t } = useMiniI18n()`）。 */
export function useMiniI18n(): {
  t: typeof t
  locale: typeof locale
  setLocale: typeof setLocale
  locales: readonly MiniLocale[]
} {
  return { t, locale, setLocale, locales: MINI_LOCALES }
}
