/**
 * H5 外壳（返回栏 / 底栏 / 左栏）的**事件驱动**刷新源。
 *
 * 背景（P2-3）：原先 app.ts 用两个常驻定时器刷外壳——`setInterval(syncChrome, 800)` 与
 * `setInterval(syncNav + refreshNotifBadge, 1200)`。它们与已有的 `hashchange` 监听重复，
 * 在移动端意味着每秒 1~2 次 `location.hash` 解析 + `querySelectorAll` 全量 DOM 扫描，
 * 页面静止时也照跑（实测反馈是持续耗电）。此处把「什么时候需要重算外壳」收敛成三类事件：
 *
 * - `route`：`hashchange` / `popstate`（浏览器前进后退不会触发 hashchange）；
 * - `title`：`<title>` 文本变化。Taro 4 的 H5 navigation-bar 是**路由之后再写** `document.title`
 *   （见 @tarojs/router 的 navigation-bar），所以 hashchange 当场读到的标题还是上一页的——
 *   这正是原实现要靠 800ms 轮询兜住的那一拍；
 * - `theme`：`documentElement[data-theme]` 属性变化（显式切换主题）或系统配色变化
 *   （`prefers-color-scheme` 媒体查询）。
 *
 * 三类之外不再有任何定时器；返回的 dispose 负责摘干净全部监听。
 */

export type ShellChangeReason = 'route' | 'title' | 'theme'

export interface ShellChangeTarget {
  window?: Window
  document?: Document
}

function resolveWindow(target?: ShellChangeTarget): (Window & typeof globalThis) | undefined {
  if (target?.window) return target.window as Window & typeof globalThis
  return typeof window !== 'undefined' ? window : undefined
}

function resolveDocument(target?: ShellChangeTarget): Document | undefined {
  if (target?.document) return target.document
  return typeof document !== 'undefined' ? document : undefined
}

/**
 * 订阅外壳变更。handler 在**任一**原因命中时被调用，reason 用于区分是否需要顺带刷新未读红点。
 * 返回 unsubscribe；window/document 不可用（weapp / SSR）时返回空函数，调用方无需分支。
 */
export function subscribeShellChanges(
  handler: (reason: ShellChangeReason) => void,
  target?: ShellChangeTarget,
): () => void {
  const win = resolveWindow(target)
  const doc = resolveDocument(target)
  if (!win || !doc) return () => undefined

  const onRoute = () => handler('route')
  const onTheme = () => handler('theme')
  win.addEventListener('hashchange', onRoute)
  win.addEventListener('popstate', onRoute)

  const observers: MutationObserver[] = []
  if (typeof MutationObserver !== 'undefined') {
    // 标题：优先只看 <title> 自身，取不到时退化为观察 <head> 子树（Taro 可能整体重建 title 节点）
    const titleNode = doc.querySelector('title')
    const titleHost = titleNode ?? doc.head
    if (titleHost) {
      const titleObserver = new MutationObserver(() => handler('title'))
      titleObserver.observe(titleHost, { childList: true, characterData: true, subtree: true })
      observers.push(titleObserver)
    }
    // 主题：theme.ts 的 applyDomTheme 写 documentElement.dataset.theme
    if (doc.documentElement) {
      const themeObserver = new MutationObserver((records) => {
        if (records.some((r) => r.attributeName === 'data-theme')) handler('theme')
      })
      themeObserver.observe(doc.documentElement, { attributes: true, attributeFilter: ['data-theme'] })
      observers.push(themeObserver)
    }
  }

  // 系统配色：matchMedia 在部分环境（jsdom / 老宿主）不存在，按可用性挂载
  let media: MediaQueryList | undefined
  const bindMedia = (list: MediaQueryList) => {
    if (typeof list.addEventListener === 'function') {
      list.addEventListener('change', onTheme)
      return () => list.removeEventListener('change', onTheme)
    }
    // Safari 13 及更早只有 addListener
    const legacy = list as MediaQueryList & { addListener?: (cb: () => void) => void; removeListener?: (cb: () => void) => void }
    legacy.addListener?.(onTheme)
    return () => legacy.removeListener?.(onTheme)
  }
  let unbindMedia: (() => void) | undefined
  if (typeof win.matchMedia === 'function') {
    media = win.matchMedia('(prefers-color-scheme: dark)')
    unbindMedia = bindMedia(media)
  }

  return () => {
    win.removeEventListener('hashchange', onRoute)
    win.removeEventListener('popstate', onRoute)
    observers.forEach((o) => o.disconnect())
    unbindMedia?.()
  }
}
