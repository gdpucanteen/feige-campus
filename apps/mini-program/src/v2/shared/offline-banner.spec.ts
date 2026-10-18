/**
 * 全局断网提示条单测。
 *
 * 覆盖点：
 *  - initOfflineBanner 幂等安装 + 启动快照（networkType=none 即离线）+ 订阅回调；
 *  - weapp 口径：断网 / 恢复各一条 toast，同向重复不叠 toast，不创建 DOM 浮层；
 *  - H5 口径：body 顶固定条，断网 translateY(0)、恢复 translateY(-100%)，且不弹 toast；
 *  - 旧版 Taro 缺 getNetworkType / onNetworkStatusChange 时不崩（可选链契约）。
 */
import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'

const { taro } = vi.hoisted(() => ({
  taro: {
    getNetworkType: vi.fn(() => Promise.resolve({ networkType: 'wifi' })),
    onNetworkStatusChange: vi.fn(),
    showToast: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

type OfflineBannerModule = typeof import('./offline-banner')

/** 模块级可变状态（installed / banner / wasOffline）需全新实例隔离。 */
async function freshModule(): Promise<OfflineBannerModule> {
  vi.resetModules()
  return import('./offline-banner')
}

/** 取订阅回调（init 后 onNetworkStatusChange 的第一个参数）。 */
function networkStatusCallback(): (res: { isConnected: boolean }) => void {
  const calls = vi.mocked(taro.onNetworkStatusChange).mock.calls
  expect(calls.length).toBeGreaterThan(0)
  return calls[calls.length - 1]?.[0] as (res: { isConnected: boolean }) => void
}

function bannerEl(): HTMLDivElement | null {
  return document.getElementById('feige-offline-banner') as HTMLDivElement | null
}

afterEach(() => {
  bannerEl()?.remove()
  vi.unstubAllEnvs()
})

describe('initOfflineBanner：安装与幂等', () => {
  it('安装一次：取网络类型快照 + 订阅网络状态变化', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const m = await freshModule()
    m.initOfflineBanner()
    expect(taro.getNetworkType).toHaveBeenCalledTimes(1)
    expect(taro.onNetworkStatusChange).toHaveBeenCalledTimes(1)
  })

  it('重复调用不重复安装（installed 守卫）', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const m = await freshModule()
    m.initOfflineBanner()
    m.initOfflineBanner()
    m.initOfflineBanner()
    expect(taro.getNetworkType).toHaveBeenCalledTimes(1)
    expect(taro.onNetworkStatusChange).toHaveBeenCalledTimes(1)
  })

  it('启动即离线：快照 networkType=none 直接顶出断网提示', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    vi.mocked(taro.getNetworkType).mockResolvedValueOnce({ networkType: 'none' })
    const m = await freshModule()
    m.initOfflineBanner()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledTimes(1)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '网络连接已断开', icon: 'none', duration: 2000 })
  })

  it('启动快照 networkType=wifi：视为在线，不弹提示', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const m = await freshModule()
    m.initOfflineBanner()
    await flushPromises()
    expect(taro.showToast).not.toHaveBeenCalled()
  })

  it('启动快照失败（getNetworkType reject）：静默吞掉，不弹提示', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    vi.mocked(taro.getNetworkType).mockRejectedValueOnce(new Error('unsupported'))
    const m = await freshModule()
    m.initOfflineBanner()
    await flushPromises()
    expect(taro.showToast).not.toHaveBeenCalled()
  })
})

describe('weapp 口径：toast 存在性提示', () => {
  it('断网弹"网络连接已断开"，恢复弹"网络连接已恢复"', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const m = await freshModule()
    m.initOfflineBanner()
    const onStatusChange = networkStatusCallback()

    onStatusChange({ isConnected: false })
    expect(taro.showToast).toHaveBeenCalledTimes(1)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '网络连接已断开', icon: 'none', duration: 2000 })

    onStatusChange({ isConnected: true })
    expect(taro.showToast).toHaveBeenCalledTimes(2)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '网络连接已恢复', icon: 'none', duration: 2000 })
  })

  it('同向重复回调不叠 toast（wasOffline 去重）', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const m = await freshModule()
    m.initOfflineBanner()
    const onStatusChange = networkStatusCallback()

    onStatusChange({ isConnected: false })
    onStatusChange({ isConnected: false })
    expect(taro.showToast).toHaveBeenCalledTimes(1)
  })

  it('weapp 下不创建 DOM 固定条（无跨页浮层原语，退化为 toast）', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const m = await freshModule()
    m.initOfflineBanner()
    networkStatusCallback()({ isConnected: false })
    expect(bannerEl()).toBeNull()
  })
})

describe('H5 口径：body 顶固定条', () => {
  it('断网：创建 #feige-offline-banner 并滑入（translateY(0)），恢复滑出（translateY(-100%)）', async () => {
    vi.stubEnv('TARO_ENV', 'h5')
    const m = await freshModule()
    m.initOfflineBanner()
    const onStatusChange = networkStatusCallback()

    onStatusChange({ isConnected: false })
    const el = bannerEl()
    expect(el).not.toBeNull()
    expect(el?.textContent).toBe('网络连接已断开')
    expect(el?.style.transform).toBe('translateY(0)')
    expect(taro.showToast).not.toHaveBeenCalled()

    onStatusChange({ isConnected: true })
    expect(el?.style.transform).toBe('translateY(-100%)')
    expect(taro.showToast).not.toHaveBeenCalled()
  })

  it('H5 启动即离线：快照驱动滑入（与订阅入口互通）', async () => {
    vi.stubEnv('TARO_ENV', 'h5')
    vi.mocked(taro.getNetworkType).mockResolvedValueOnce({ networkType: 'none' })
    const m = await freshModule()
    m.initOfflineBanner()
    await flushPromises()
    expect(bannerEl()?.style.transform).toBe('translateY(0)')
  })

  it('固定条只创建一次（banner 复用，跨断网周期不重建）', async () => {
    vi.stubEnv('TARO_ENV', 'h5')
    const m = await freshModule()
    m.initOfflineBanner()
    const onStatusChange = networkStatusCallback()

    onStatusChange({ isConnected: false })
    const first = bannerEl()
    onStatusChange({ isConnected: true })
    onStatusChange({ isConnected: false })
    expect(bannerEl()).toBe(first)
  })
})

describe('旧版 Taro 兼容（可选链契约）', () => {
  it('缺 onNetworkStatusChange 时不崩', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const saved = taro.onNetworkStatusChange
    ;(taro as { onNetworkStatusChange?: unknown }).onNetworkStatusChange = undefined
    try {
      const m = await freshModule()
      expect(() => m.initOfflineBanner()).not.toThrow()
    } finally {
      ;(taro as { onNetworkStatusChange?: unknown }).onNetworkStatusChange = saved
    }
  })

  it('缺 getNetworkType 时不崩（可选链短路整条链，旧版 Taro 无此 API 也安全）', async () => {
    vi.stubEnv('TARO_ENV', 'weapp')
    const saved = taro.getNetworkType
    ;(taro as { getNetworkType?: unknown }).getNetworkType = undefined
    try {
      const m = await freshModule()
      expect(() => m.initOfflineBanner()).not.toThrow()
      await flushPromises()
      expect(taro.showToast).not.toHaveBeenCalled()
    } finally {
      ;(taro as { getNetworkType?: unknown }).getNetworkType = saved
    }
  })
})
