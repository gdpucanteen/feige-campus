import { afterEach, describe, expect, it, vi } from 'vitest'
import { installH5PullRefresh, resolvePagePullDownHandler } from './pull-refresh-gesture'

function touch(type: 'touchstart' | 'touchmove' | 'touchend' | 'touchcancel', y: number, target: EventTarget = document.body) {
  const event = new Event(type, { bubbles: true, cancelable: true })
  Object.assign(event, { touches: type === 'touchend' ? [] : [{ screenY: y }], changedTouches: [{ screenY: y }] })
  target.dispatchEvent(event)
  return event
}

function pageWithPullDownRefresh(...handlers: Array<() => unknown>) {
  const page = document.createElement('div')
  page.className = 'taro_page'
  const stored = handlers.length > 1 ? handlers : handlers[0]
  Object.assign(page, { __page: { $options: { onPullDownRefresh: stored } } })
  document.body.append(page)
  return page
}

/** 放掉 Promise 链上的微任务。 */
const flush = () => new Promise((resolve) => setTimeout(resolve, 0))

describe('H5 下拉刷新手势（P2-1）', () => {
  const disposers: Array<() => void> = []
  const install = () => {
    const dispose = installH5PullRefresh()
    disposers.push(dispose)
    return dispose
  }

  afterEach(() => {
    disposers.splice(0).forEach((dispose) => dispose())
    document.body.innerHTML = ''
    document.body.classList.remove('h5-embed-preview')
  })

  it('顶部下拉越过阈值松手 → 调用当前页注册的 onPullDownRefresh', async () => {
    const handler = vi.fn(() => Promise.resolve())
    pageWithPullDownRefresh(handler)
    install()

    touch('touchstart', 100)
    touch('touchmove', 200) // dy=100 → pull=50
    const move = touch('touchmove', 340) // dy=240 → 触顶 110
    expect(move.defaultPrevented).toBe(true) // 拖拽期间接管，避免浏览器橡皮筋
    const indicator = document.getElementById('h5-pull-refresh') as HTMLElement
    expect(indicator.dataset.state).toBe('ready')
    expect(indicator.textContent).toBe('松开立即刷新')

    touch('touchend', 340)
    expect(handler).toHaveBeenCalledTimes(1)
    expect(indicator.dataset.state).toBe('refreshing')
    await flush()
    expect(indicator.dataset.state).toBe('idle')
  })

  it('未越阈值就松手 → 不触发，指示条收回', () => {
    const handler = vi.fn()
    pageWithPullDownRefresh(handler)
    install()
    touch('touchstart', 100)
    touch('touchmove', 140) // dy=40 → pull=20 < 60
    const indicator = document.getElementById('h5-pull-refresh') as HTMLElement
    expect(indicator.dataset.state).toBe('idle')
    touch('touchend', 140)
    expect(handler).not.toHaveBeenCalled()
    expect(indicator.style.height).toBe('0px')
  })

  it('向上滑不接管（页面照常滚动）', () => {
    pageWithPullDownRefresh(vi.fn())
    install()
    touch('touchstart', 300)
    const move = touch('touchmove', 200)
    expect(move.defaultPrevented).toBe(false)
  })

  it('页面已滚动到非顶部时不武装', () => {
    const handler = vi.fn()
    pageWithPullDownRefresh(handler)
    install()
    const scroller = { scrollTop: 120 } as unknown as Element
    Object.defineProperty(document, 'scrollingElement', { value: scroller, configurable: true })
    try {
      touch('touchstart', 100)
      touch('touchmove', 400)
      touch('touchend', 400)
      expect(handler).not.toHaveBeenCalled()
    } finally {
      Object.defineProperty(document, 'scrollingElement', { value: document.documentElement, configurable: true })
    }
  })

  it('触摸起点落在已滚动的内部容器里时不武装', () => {
    const handler = vi.fn()
    pageWithPullDownRefresh(handler)
    install()
    const inner = document.createElement('div')
    inner.style.overflowY = 'auto'
    Object.defineProperty(inner, 'scrollTop', { value: 80, configurable: true })
    document.body.append(inner)
    touch('touchstart', 100, inner)
    touch('touchmove', 400, inner)
    touch('touchend', 400, inner)
    expect(handler).not.toHaveBeenCalled()
  })

  it('该页没注册回调 → 不触发也不报错', () => {
    const page = document.createElement('div')
    page.className = 'taro_page'
    document.body.append(page)
    install()
    touch('touchstart', 100)
    touch('touchmove', 400)
    expect(() => touch('touchend', 400)).not.toThrow()
    expect((document.getElementById('h5-pull-refresh') as HTMLElement).dataset.state).toBe('idle')
  })

  it('刷新进行中再次下拉不重入', async () => {
    let release: () => void = () => undefined
    const handler = vi.fn(() => new Promise<void>((resolve) => { release = resolve }))
    pageWithPullDownRefresh(handler)
    install()

    touch('touchstart', 100)
    touch('touchmove', 400)
    touch('touchend', 400)
    expect(handler).toHaveBeenCalledTimes(1)

    touch('touchstart', 100)
    touch('touchmove', 400)
    touch('touchend', 400)
    expect(handler).toHaveBeenCalledTimes(1)
    release()
    await flush()
  })

  it('回调抛错/拒绝不影响指示条收起', async () => {
    const handler = vi.fn(() => Promise.reject(new Error('boom')))
    pageWithPullDownRefresh(handler)
    install()
    touch('touchstart', 100)
    touch('touchmove', 400)
    touch('touchend', 400)
    await flush()
    const indicator = document.getElementById('h5-pull-refresh') as HTMLElement
    expect(indicator.dataset.state).toBe('idle')
    expect(indicator.style.height).toBe('0px')
  })

  it('多次 usePullDownRefresh 注册（数组形态）→ 全部执行', () => {
    const a = vi.fn()
    const b = vi.fn()
    pageWithPullDownRefresh(a, b)
    install()
    touch('touchstart', 100)
    touch('touchmove', 400)
    touch('touchend', 400)
    expect(a).toHaveBeenCalledTimes(1)
    expect(b).toHaveBeenCalledTimes(1)
  })

  it('编辑器画布（h5-embed-preview）里不生效', () => {
    const handler = vi.fn()
    pageWithPullDownRefresh(handler)
    document.body.classList.add('h5-embed-preview')
    install()
    touch('touchstart', 100)
    touch('touchmove', 400)
    touch('touchend', 400)
    expect(handler).not.toHaveBeenCalled()
  })

  it('卸载后不再响应，指示条一并移除', () => {
    const handler = vi.fn()
    pageWithPullDownRefresh(handler)
    const dispose = install()
    dispose()
    touch('touchstart', 100)
    touch('touchmove', 400)
    touch('touchend', 400)
    expect(handler).not.toHaveBeenCalled()
    expect(document.getElementById('h5-pull-refresh')).toBeNull()
  })

  it('隐藏的旧页面实例（display:none）不参与判定，取当前可见页', () => {
    const old = document.createElement('div')
    old.className = 'taro_page'
    old.style.display = 'none'
    Object.assign(old, { __page: { $options: { onPullDownRefresh: vi.fn() } } })
    document.body.append(old)
    const current = vi.fn()
    pageWithPullDownRefresh(current)
    expect(resolvePagePullDownHandler(document)).toBe(current)
  })
})
