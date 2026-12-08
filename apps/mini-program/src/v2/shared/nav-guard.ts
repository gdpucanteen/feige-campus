/**
 * 跳转兜底（weapp）——把「点了没反应」的三类运行时原因收口到一处。
 *
 * 背景（2026-11 真机实测口径）：
 *  1. 页面栈满：微信 navigateTo 上限 10 层，第 11 次直接 fail（`webview count limit exceed`）。
 *     用户连续「帖子 → 作者 → 帖子」浏览几轮后，再点任何卡片都没反应，看起来就是"跳转不了"。
 *  2. 误跳 tab 页：navigateTo 到 tabBar 页一律 fail（`can not navigateTo a tabbar page`）。
 *     真机只报一句 warning，界面上什么都没发生。这里按路径自动改走 switchTab。
 *  3. fail 静默：绝大多数调用是 `void Taro.navigateTo({url})`，失败连提示都没有。
 *     这里统一补一条 toast + 诊断记录（recordCrash 由调用方注入，避免本模块反向依赖 app.ts）。
 *
 * 只包 navigateTo：switchTab/redirectTo 本身没有上述两个坑。开关在 app.ts 里按 TARO_ENV 决定。
 */
import Taro from '@tarojs/taro'

/** tabBar 三页（与 app.config.ts 的 tabBar.list、custom-tab-bar 的 TAB_PAGES 同源同序）。 */
export const TAB_PAGE_PATHS = [
  '/v2/pages/feed/index',
  '/v2/pages/dm-list/index',
  '/v2/pages/profile/index',
] as const

/** 微信页面栈硬上限 10 层；留一层给系统页/错误页，第 9 层就改走 redirectTo。 */
export const STACK_LIMIT = 9

export interface NavGuardDeps {
  getCurrentPages: () => Array<{ route?: string }>
  navigateTo: (options: { url: string; fail?: (error: unknown) => void }) => Promise<unknown>
  redirectTo: (options: { url: string }) => Promise<unknown>
  switchTab: (options: { url: string }) => Promise<unknown>
  onFailure: (error: unknown, url: string) => void
  onStackFallback: (url: string) => void
}

type NavKind = 'switchTab' | 'redirectTo' | 'navigateTo'

/** 去掉 query/hash，得到可比较的页面路径。 */
export function pagePathOf(url: string): string {
  const hash = url.split('#')[0] ?? ''
  return hash.split('?')[0] ?? ''
}

/**
 * 纯决策函数：给定目标 url 与当前页面栈深度，决定走哪个 API。
 * 抽成纯函数是为了单测能直接钉住优先级（tab 页 > 栈深 > 普通推入）。
 */
export function resolveNavKind(url: string, stackDepth: number): NavKind {
  const path = pagePathOf(url)
  if ((TAB_PAGE_PATHS as readonly string[]).includes(path)) return 'switchTab'
  if (stackDepth >= STACK_LIMIT) return 'redirectTo'
  return 'navigateTo'
}

function defaultDeps(): NavGuardDeps {
  return {
    getCurrentPages: () => {
      try {
        return (Taro.getCurrentPages?.() ?? []) as Array<{ route?: string }>
      } catch {
        return []
      }
    },
    navigateTo: (options) => Taro.navigateTo(options as Parameters<typeof Taro.navigateTo>[0]),
    redirectTo: (options) => Taro.redirectTo(options as Parameters<typeof Taro.redirectTo>[0]),
    switchTab: (options) => Taro.switchTab(options as Parameters<typeof Taro.switchTab>[0]),
    onFailure: () => undefined,
    onStackFallback: () => undefined,
  }
}

let deps: NavGuardDeps = defaultDeps()
let installed = false

/** 测试注入依赖；生产不调。 */
export function __setNavGuardDeps(next: Partial<NavGuardDeps>): void {
  deps = { ...defaultDeps(), ...next }
  installed = false
}

/**
 * 带兜底的跳转（等价于 Taro.navigateTo，但会按需要降级/改道）。
 * 返回值与 Taro.navigateTo 一致：Promise，失败 reject，便于既有 `.catch` 继续生效。
 */
export function navigateWithGuard(url: string, options: { fail?: (error: unknown) => void } = {}): Promise<unknown> {
  if (!url) return Promise.resolve()
  const kind = resolveNavKind(url, deps.getCurrentPages().length)
  if (kind === 'switchTab') {
    // switchTab 不接受 query；tab 页本身不需要参数
    return deps.switchTab({ url: pagePathOf(url) })
  }
  if (kind === 'redirectTo') {
    deps.onStackFallback(url)
    return deps.redirectTo({ url })
  }
  const fail = (error: unknown): void => {
    options.fail?.(error)
    deps.onFailure(error, url)
  }
  return deps.navigateTo({ url, fail })
}

/**
 * 安装全局兜底：把 Taro.navigateTo 换成带守卫的实现。
 * 只替换一次；H5 端不安装（H5 路由没有页面栈/tab 页限制，改动只会带来回归面）。
 */
export function installNavGuard(): void {
  if (installed) return
  const taro = Taro as unknown as { navigateTo?: (options: { url?: string; fail?: (error: unknown) => void }) => Promise<unknown> }
  const original = taro.navigateTo
  if (typeof original !== 'function') return
  installed = true
  taro.navigateTo = (options) => {
    const url = typeof options?.url === 'string' ? options.url : ''
    if (!url) return original(options)
    const kind = resolveNavKind(url, deps.getCurrentPages().length)
    // 两道改道都需要改写 options：tab 页丢 query 走 switchTab；栈满原地换 redirectTo
    if (kind !== 'navigateTo') return navigateWithGuard(url, { fail: options?.fail })
    const fail = (error: unknown): void => {
      options?.fail?.(error)
      deps.onFailure(error, url)
    }
    return original({ ...options, url, fail })
  }
}
