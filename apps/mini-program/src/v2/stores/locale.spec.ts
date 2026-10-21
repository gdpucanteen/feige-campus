import { afterEach, beforeEach, describe, expect, it } from 'vitest'

/**
 * locale store（R-15 第一刀）：跨页共享「语言切换立即生效」。
 *
 * 断言重点：
 * 1) 单一状态源——store.current 与 i18n.locale 始终一致（同一 ref，无双写）；
 * 2) 跨页消费方共享同一个 store 实例（页面 A 切换，页面 B 立即看到）；
 * 3) allowlist——非法语言被拒绝且不改变当前语言/不写坏存储。
 */
const { setActivePinia, createPinia } = await import('pinia')
const { locale, setLocale, MINI_LOCALES } = await import('../i18n')
const { useLocaleStore } = await import('./locale')

// 环境兼容：Node 26 + jsdom 下 window.localStorage 可能不可用（--localstorage-file 未提供）。
// 本 spec 要验证“store 不另写 storage”，需要一个真实语义的内存实现。
const storageAvailable = (() => {
  try {
    return Boolean(window.localStorage)
  } catch {
    return false
  }
})()
if (!storageAvailable) {
  const memory = new Map<string, string>()
  Object.defineProperty(window, 'localStorage', {
    configurable: true,
    value: {
      get length() { return memory.size },
      clear: () => { memory.clear() },
      getItem: (key: string) => memory.get(key) ?? null,
      key: (index: number) => [...memory.keys()][index] ?? null,
      removeItem: (key: string) => { memory.delete(key) },
      setItem: (key: string, value: string) => { memory.set(key, String(value)) },
    } as Storage,
  })
}

describe('locale store（Pinia）', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    setLocale('zh-CN')
  })

  afterEach(() => {
    // 语言是全局单例：用例结束复原，避免污染同文件后续用例。
    setLocale('zh-CN')
  })

  it('current 直接镜像 i18n.locale（单一状态源，不保存第二份 locale）', () => {
    const store = useLocaleStore()
    expect(store.current).toBe('zh-CN')
    expect(store.current).toBe(locale.value)
    expect(store.locales).toEqual(MINI_LOCALES)
  })

  it('页面 A 切换语言 → i18n 与页面 B 的 store 同步生效（跨页场景）', () => {
    const pageA = useLocaleStore()
    const pageB = useLocaleStore()
    // 同一 Pinia 实例下 store 是同一个对象：跨页共享，而不是各自持有副本。
    expect(pageA).toBe(pageB)

    expect(pageA.setLocale('en-US')).toBe(true)
    expect(locale.value).toBe('en-US')
    expect(pageA.current).toBe('en-US')
    expect(pageB.current).toBe('en-US')

    expect(pageB.setLocale('zh-TW')).toBe(true)
    expect(locale.value).toBe('zh-TW')
    expect(pageA.current).toBe('zh-TW')
  })

  it('allowlist：非法语言被拒绝且不改当前语言', () => {
    const store = useLocaleStore()
    const before = locale.value
    // @ts-expect-error 非法值必须被运行时拒绝
    expect(store.setLocale('fr-FR')).toBe(false)
    expect(locale.value).toBe(before)
    expect(store.current).toBe(before)
  })

  it('语言切换持久化仍由 i18n 单点负责（store 不另写 storage）', () => {
    const store = useLocaleStore()
    const before = window.localStorage.length
    store.setLocale('en-US')
    // 只有 i18n 运行时的 feige.mini.locale 这一处写入；store 不写第二套 key。
    expect(window.localStorage.getItem('feige.mini.locale')).toBe('en-US')
    expect(window.localStorage.length).toBe(before)
    store.setLocale('zh-CN')
    expect(window.localStorage.getItem('feige.mini.locale')).toBe('zh-CN')
    expect(window.localStorage.length).toBe(before)
  })
})
