/**
 * useNetworkStatus composable 补充测试 — 重发失败/存储恢复/在线不提示/带 Token 请求头
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const mockGetNetworkType = vi.fn()
const mockOnNetworkStatusChange = vi.fn()
const mockGetStorageSync = vi.fn()
const mockSetStorageSync = vi.fn()
const mockRequest = vi.fn()
const mockShowToast = vi.fn()
// BUG-9修复: 捕获 onUnmounted 回调以模拟卸载竞态（vi.hoisted 供 vi.mock 工厂引用）
const { mockOnUnmounted } = vi.hoisted(() => ({ mockOnUnmounted: vi.fn() }))

vi.mock('@tarojs/taro', () => ({
  default: {
    getNetworkType: (...args: unknown[]) => mockGetNetworkType(...args),
    onNetworkStatusChange: (...args: unknown[]) => mockOnNetworkStatusChange(...args),
    offNetworkStatusChange: vi.fn(),
    getStorageSync: (...args: unknown[]) => mockGetStorageSync(...args),
    setStorageSync: (...args: unknown[]) => mockSetStorageSync(...args),
    request: (...args: unknown[]) => mockRequest(...args),
    showToast: (...args: unknown[]) => mockShowToast(...args),
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStoreInjected: () => ({ accessToken: ['supp', 'token'].join('-') }),
}))

vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: mockOnUnmounted }
})

import { useNetworkStatus } from './useNetworkStatus'

describe('useNetworkStatus 补充', () => {
  let networkChangeCallback: ((res: { networkType: string }) => void) | null = null

  beforeEach(() => {
    vi.clearAllMocks()
    networkChangeCallback = null
    mockGetNetworkType.mockResolvedValue({ networkType: '4g' })
    mockOnNetworkStatusChange.mockImplementation((cb: (res: { networkType: string }) => void) => {
      networkChangeCallback = cb
    })
    mockGetStorageSync.mockReturnValue([])
    mockRequest.mockResolvedValue({ statusCode: 200 })
  })

  it('重发失败后请求重新入队', async () => {
    const { offlineQueue, enqueueOffline } = useNetworkStatus()
    await vi.waitFor(() => expect(mockOnNetworkStatusChange).toHaveBeenCalled())
    networkChangeCallback?.({ networkType: 'none' })
    enqueueOffline({ url: '/v1/fail', method: 'GET' })
    mockRequest.mockRejectedValueOnce(new Error('net'))
    networkChangeCallback?.({ networkType: 'wifi' })
    await vi.waitFor(() => {
      expect(offlineQueue.value.length).toBe(1)
    })
    expect(offlineQueue.value[0].url).toBe('/v1/fail')
  })

  it('从存储恢复队列（数组）', async () => {
    mockGetStorageSync.mockReturnValue([{ url: '/old', method: 'GET', timestamp: 1 }])
    const { offlineQueue } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(offlineQueue.value.length).toBe(1)
    })
    expect(offlineQueue.value[0].url).toBe('/old')
  })

  it('存储恢复非数组时忽略', async () => {
    mockGetStorageSync.mockReturnValue({ not: 'array' })
    const { offlineQueue } = useNetworkStatus()
    await vi.waitFor(() => expect(mockOnNetworkStatusChange).toHaveBeenCalled())
    expect(offlineQueue.value.length).toBe(0)
  })

  it('重发请求携带 Authorization Token', async () => {
    const { enqueueOffline } = useNetworkStatus()
    await vi.waitFor(() => expect(mockOnNetworkStatusChange).toHaveBeenCalled())
    networkChangeCallback?.({ networkType: 'none' })
    enqueueOffline({ url: '/v1/auth', method: 'POST', data: { a: 1 } })
    networkChangeCallback?.({ networkType: 'wifi' })
    await vi.waitFor(() => expect(mockRequest).toHaveBeenCalled())
    const arg = mockRequest.mock.calls[0][0]
    expect(arg.header.Authorization).toBe('Bearer supp-token')
    expect(arg.data).toEqual({ a: 1 })
    expect(arg.timeout).toBe(10000)
  })

  it('在线时 showOfflineToast 不提示', async () => {
    const { showOfflineToast } = useNetworkStatus()
    await vi.waitFor(() => expect(mockOnNetworkStatusChange).toHaveBeenCalled())
    showOfflineToast()
    expect(mockShowToast).not.toHaveBeenCalled()
  })

  // BUG-9修复回归: getNetworkType await 期间卸载时，不得再注册网络监听（防监听器泄漏）
  it('卸载先于监听注册完成时不应注册网络监听', async () => {
    let resolveNetworkType!: (v: { networkType: string }) => void
    mockGetNetworkType.mockReturnValueOnce(new Promise((r) => { resolveNetworkType = r }))

    useNetworkStatus() // initNetwork 启动，卡在 getNetworkType await

    // 组件在 await 期间卸载
    for (const [cb] of mockOnUnmounted.mock.calls) {
      ;(cb as () => void)()
    }

    // getNetworkType 完成 — 已卸载，不应注册监听
    resolveNetworkType({ networkType: 'wifi' })
    await new Promise((r) => setTimeout(r, 0))

    expect(mockOnNetworkStatusChange).not.toHaveBeenCalled()
  })
})
