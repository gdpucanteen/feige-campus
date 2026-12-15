/**
 * H5 下拉刷新手势（P2-1）。
 *
 * 背景：页面用 `usePullDownRefresh(cb)` 注册了回调，小程序端是原生下拉壳触发的；而 Taro 4 的
 * H5 端**没有任何手势实现**——`startPullDownRefresh` 只是往 eventCenter 抛事件
 * （`@tarojs/taro-h5/dist/api/ui/pull-down-refresh.js`），只有页面自己渲染出
 * `<taro-pull-to-refresh-core>` 才会有监听者。V2 页面都没渲染它，于是 feed/topics/
 * topic-feed/dm-list/chat 五处的下拉刷新在 H5 上**永远不触发**（用户下拉只会看到浏览器
 * 自身的橡皮筋）。
 *
 * 这里不再依赖任何 Taro 内部组件，自己在应用外壳装一套手势：
 *   ① 触摸起点在页面滚动顶部（且不在已滚动的内部滚动容器里）才"生根"；
 *   ② 向下拖拽 → 阻尼位移 + 顶部指示条（下拉刷新 / 松开立即刷新）；
 *   ③ 松手越过阈值 → 调用**当前页面注册的 `onPullDownRefresh`**，等待其 Promise 结束再收起。
 *
 * 触发目标取 Taro H5 路由写下的 `pageEl.__page`（`@tarojs/router` 的 `pageEl['__page'] = page`）。
 * Vue3 运行时把 hook 回调放在 `$options[lifecycle]`（见 plugin-framework-vue3 的 `createTaroHook`），
 * 因此两处都查一遍；同时兼容"多次注册 → 数组"的形态。
 */

export type PullDownHandler = () => unknown

import { t } from '../i18n'

export interface PullRefreshGestureOptions {
  /** 触发阈值（逻辑像素），默认 60。 */
  threshold?: number
  /** 拖拽位移上限，防止拉出一屏空白。 */
  maxPull?: number
  /** 取当前页面的下拉回调；缺省走 `pageEl.__page` 探测。返回 null 表示该页未注册（不拦手势）。 */
  resolveHandler?: () => PullDownHandler | null
  /** 注入点（测试用）。 */
  document?: Document
  window?: Window
}

const DEFAULT_THRESHOLD = 60
const DEFAULT_MAX_PULL = 110
/** 拖拽阻尼：手指走 2px，内容走 1px。 */
const DAMPING = 0.5

interface TouchLike {
  screenY?: number
  clientY?: number
}

function firstTouch(event: Event): TouchLike | undefined {
  const e = event as TouchEvent & { changedTouches?: ArrayLike<TouchLike> }
  const list = e.touches?.length ? e.touches : e.changedTouches
  return list?.[0] as TouchLike | undefined
}

/** 触摸起点是否落在"已经滚动过"的内部滚动容器里——是的话不能抢来做下拉刷新。 */
function insideScrolledContainer(target: EventTarget | null, doc: Document): boolean {
  let node = target as HTMLElement | null
  let depth = 0
  while (node && node !== doc.body && depth < 24) {
    if (node.scrollTop && node.scrollTop > 0) {
      const overflowY = typeof window !== 'undefined' && window.getComputedStyle
        ? window.getComputedStyle(node).overflowY
        : ''
      if (overflowY === 'auto' || overflowY === 'scroll' || overflowY === 'overlay') return true
    }
    node = node.parentElement
    depth += 1
  }
  return false
}

function pageScrollTop(doc: Document): number {
  const scroller = doc.scrollingElement as HTMLElement | null
  return scroller ? scroller.scrollTop : 0
}

/** 从 Taro 路由挂载的页面元素上取 `onPullDownRefresh`。 */
export function resolvePagePullDownHandler(doc: Document): PullDownHandler | null {
  const pages = doc.querySelectorAll<HTMLElement & { __page?: unknown }>('.taro_page')
  for (let index = pages.length - 1; index >= 0; index -= 1) {
    const el = pages[index]
    if (pages.length > 1) {
      const style = typeof window !== 'undefined' && window.getComputedStyle ? window.getComputedStyle(el) : null
      if (style && style.display === 'none') continue // page hidden by Taro
    }
    const page = el.__page as { onPullDownRefresh?: unknown; $options?: { onPullDownRefresh?: unknown } } | undefined
    const raw = page?.onPullDownRefresh ?? page?.$options?.onPullDownRefresh
    if (Array.isArray(raw)) {
      const fns = raw.filter((fn): fn is PullDownHandler => typeof fn === 'function')
      if (!fns.length) return null
      return () => fns.forEach((fn) => fn())
    }
    if (typeof raw === 'function') return raw as PullDownHandler
    return null
  }
  return null
}

/**
 * 安装 H5 下拉刷新手势，返回卸载函数。非 H5（无 document / 无 touch 宿主）返回空函数。
 */
export function installH5PullRefresh(options: PullRefreshGestureOptions = {}): () => void {
  const doc = options.document ?? (typeof document !== 'undefined' ? document : undefined)
  const win = options.window ?? (typeof window !== 'undefined' ? window : undefined)
  if (!doc || !win || !doc.body) return () => undefined

  const threshold = options.threshold ?? DEFAULT_THRESHOLD
  const maxPull = options.maxPull ?? DEFAULT_MAX_PULL
  const resolveHandler = options.resolveHandler ?? (() => resolvePagePullDownHandler(doc))

  const indicator = doc.createElement('div')
  indicator.id = 'h5-pull-refresh'
  indicator.setAttribute('role', 'status')
  indicator.setAttribute('aria-live', 'polite')
  indicator.dataset.state = 'idle'
  doc.body.append(indicator)

  let armed = false
  let startY = 0
  let pull = 0
  let refreshing = false

  const paint = (state: 'idle' | 'ready' | 'refreshing') => {
    indicator.dataset.state = state
    indicator.textContent = state === 'refreshing'
      ? t('mini.misc.refreshRefreshing')
      : state === 'ready' ? t('mini.misc.refreshReady') : t('mini.misc.refreshPull')
    indicator.style.height = state === 'refreshing' ? `${threshold}px` : `${pull}px`
  }
  const reset = () => {
    armed = false
    pull = 0
    paint('idle')
  }

  const onTouchStart = (event: Event) => {
    if (refreshing) return
    if (doc.body.classList.contains('h5-embed-preview')) return
    if (pageScrollTop(doc) > 0) return
    if (insideScrolledContainer(event.target, doc)) return
    const touch = firstTouch(event)
    if (!touch) return
    armed = true
    startY = touch.screenY ?? touch.clientY ?? 0
    pull = 0
  }

  const onTouchMove = (event: Event) => {
    if (!armed || refreshing) return
    const touch = firstTouch(event)
    if (!touch) return
    const dy = (touch.screenY ?? touch.clientY ?? 0) - startY
    if (dy <= 0) {
      // 向上滑：交给页面正常滚动，指示条收回
      if (pull !== 0) { pull = 0; paint('idle') }
      return
    }
    pull = Math.min(maxPull, dy * DAMPING)
    if (event.cancelable) event.preventDefault()
    paint(pull >= threshold ? 'ready' : 'idle')
  }

  const onTouchEnd = () => {
    if (!armed || refreshing) return
    armed = false
    if (pull < threshold) {
      reset()
      return
    }
    const handler = resolveHandler()
    if (!handler) {
      reset()
      return
    }
    refreshing = true
    paint('refreshing')
    // 同步调用（不吃一个额外的 microtask：越早发出请求，用户等得越短）；
    // 回调抛错或返回 rejected Promise 都只影响收尾时机，不影响指示条回落。
    let pending: unknown
    try {
      pending = handler()
    } catch {
      pending = undefined
    }
    Promise.resolve(pending)
      .catch(() => undefined)
      .finally(() => {
        refreshing = false
        reset()
      })
  }

  const listenerOptions = { passive: false } as AddEventListenerOptions
  doc.addEventListener('touchstart', onTouchStart, listenerOptions)
  doc.addEventListener('touchmove', onTouchMove, listenerOptions)
  doc.addEventListener('touchend', onTouchEnd, listenerOptions)
  doc.addEventListener('touchcancel', onTouchEnd, listenerOptions)

  return () => {
    doc.removeEventListener('touchstart', onTouchStart, listenerOptions)
    doc.removeEventListener('touchmove', onTouchMove, listenerOptions)
    doc.removeEventListener('touchend', onTouchEnd, listenerOptions)
    doc.removeEventListener('touchcancel', onTouchEnd, listenerOptions)
    indicator.remove()
  }
}
