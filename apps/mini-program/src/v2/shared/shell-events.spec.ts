import { afterEach, describe, expect, it, vi } from 'vitest'
import { subscribeShellChanges, type ShellChangeReason } from './shell-events'

/** 把 MutationObserver 的微任务回调放掉。 */
const flush = () => new Promise((resolve) => setTimeout(resolve, 0))

describe('subscribeShellChanges（H5 外壳事件源，P2-3）', () => {
  const disposers: Array<() => void> = []
  const originalMatchMedia = window.matchMedia

  const subscribe = () => {
    const seen: ShellChangeReason[] = []
    const dispose = subscribeShellChanges((reason) => seen.push(reason))
    disposers.push(dispose)
    return seen
  }

  afterEach(() => {
    disposers.splice(0).forEach((dispose) => dispose())
    window.matchMedia = originalMatchMedia
    document.documentElement.removeAttribute('data-theme')
    document.title = 'feige'
  })

  it('hashchange 与 popstate 都归为 route（前进后退不发 hashchange）', () => {
    const seen = subscribe()
    window.dispatchEvent(new Event('hashchange'))
    window.dispatchEvent(new Event('popstate'))
    expect(seen).toEqual(['route', 'route'])
  })

  it('document.title 变化归为 title（Taro 路由之后再写标题的那一拍）', async () => {
    const seen = subscribe()
    document.title = '广场'
    await flush()
    expect(seen).toEqual(['title'])
  })

  it('data-theme 属性变化归为 theme，其它属性变化不触发', async () => {
    const seen = subscribe()
    document.documentElement.setAttribute('lang', 'zh-CN')
    await flush()
    expect(seen).toEqual([])
    document.documentElement.dataset.theme = 'dark'
    await flush()
    expect(seen).toEqual(['theme'])
  })

  it('系统配色变化归为 theme（matchMedia change）', () => {
    const listeners: Array<() => void> = []
    window.matchMedia = ((query: string) => ({
      matches: false,
      media: query,
      addEventListener: (_: string, cb: () => void) => { listeners.push(cb) },
      removeEventListener: (_: string, cb: () => void) => {
        const i = listeners.indexOf(cb)
        if (i >= 0) listeners.splice(i, 1)
      },
    })) as unknown as typeof window.matchMedia

    const seen = subscribe()
    expect(listeners).toHaveLength(1)
    listeners[0]()
    expect(seen).toEqual(['theme'])
  })

  it('matchMedia 缺失时不崩且照常工作（老宿主 / 精简环境）', () => {
    window.matchMedia = undefined as unknown as typeof window.matchMedia
    const seen = subscribe()
    window.dispatchEvent(new Event('hashchange'))
    expect(seen).toEqual(['route'])
  })

  it('dispose 之后不再收到任何事件（监听与观察器都摘干净）', async () => {
    const seen: ShellChangeReason[] = []
    const dispose = subscribeShellChanges((reason) => seen.push(reason))
    window.dispatchEvent(new Event('hashchange'))
    expect(seen).toEqual(['route'])
    dispose()

    window.dispatchEvent(new Event('hashchange'))
    window.dispatchEvent(new Event('popstate'))
    document.title = '话题'
    document.documentElement.dataset.theme = 'light'
    await flush()
    expect(seen).toEqual(['route'])
  })

  it('window/document 不可用时返回空函数（weapp / SSR 分支）', () => {
    const handler = vi.fn()
    const dispose = subscribeShellChanges(handler, {
      window: undefined,
      document: undefined,
    })
    expect(typeof dispose).toBe('function')
    expect(() => dispose()).not.toThrow()
    expect(handler).not.toHaveBeenCalled()
  })
})
