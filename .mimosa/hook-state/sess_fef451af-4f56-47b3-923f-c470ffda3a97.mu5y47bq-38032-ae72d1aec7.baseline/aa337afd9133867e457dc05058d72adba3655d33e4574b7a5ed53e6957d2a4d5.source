/**
 * useNetworkStatus composable 单元测试
 * 覆盖在线/离线检测、离线请求队列、自动重发
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const mockGetNetworkType = vi.fn()
const mockOnNetworkStatusChange = vi.fn()
const mockOffNetworkStatusChange = vi.fn()
const mockGetStorageSync = vi.fn()
const mockSetStorageSync = vi.fn()
const mockRequest = vi.fn()
const mockShowToast = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    getNetworkType: (...args: unknown[]) => mockGetNetworkType(...args),
    onNetworkStatusChange: (...args: unknown[]) => mockOnNetworkStatusChange(...args),
    offNetworkStatusChange: (...args: unknown[]) => mockOffNetworkStatusChange(...args),
    getStorageSync: (...args: unknown[]) => mockGetStorageSync(...args),
    setStorageSync: (...args: unknown[]) => mockSetStorageSync(...args),
    request: (...args: unknown[]) => mockRequest(...args),
    showToast: (...args: unknown[]) => mockShowToast(...args),
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStoreInjected: () => ({ accessToken: ['test', 'token'].join('-') }),
}))

// Mock onUnmounted
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import { useNetworkStatus } from './useNetworkStatus'

describe('useNetworkStatus', () => {
  let networkChangeCallback: ((res: { networkType: string }) => void) | null = null

  beforeEach(() => {
    vi.clearAllMocks()
    networkChangeCallback = null
    mockGetNetworkType.mockResolvedValue({ networkType: 'wifi' })
    mockOnNetworkStatusChange.mockImplementation((cb: (res: { networkType: string }) => void) => {
      networkChangeCallback = cb
    })
    mockGetStorageSync.mockReturnValue([])
    mockRequest.mockResolvedValue({ statusCode: 200 })
  })

  it('初始化后 isOnline 应为 true（wifi 网络）', async () => {
    const { isOnline } = useNetworkStatus()
    // 等待 initNetwork 完成
    await vi.waitFor(() => {
      expect(isOnline.value).toBe(true)
    })
  })

  it('networkType 应反映当前网络类型', async () => {
    const { networkType } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(networkType.value).toBe('wifi')
    })
  })

  it('网络变为 none 时 isOnline 应为 false', async () => {
    const { isOnline } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(isOnline.value).toBe(true)
    })
    if (networkChangeCallback) {
      networkChangeCallback({ networkType: 'none' })
    }
    expect(isOnline.value).toBe(false)
  })

  it('enqueueOffline 应将请求加入队列', async () => {
    const { offlineQueue, enqueueOffline } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(offlineQueue.value).toEqual([])
    })
    enqueueOffline({ url: '/v1/test', method: 'POST', data: { a: 1 } })
    expect(offlineQueue.value).toHaveLength(1)
    expect(offlineQueue.value[0].url).toBe('/v1/test')
    expect(offlineQueue.value[0].timestamp).toBeGreaterThan(0)
  })

  it('enqueueOffline 超过 MAX_QUEUE_SIZE 时应淘汰最旧的', async () => {
    const { offlineQueue, enqueueOffline } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(offlineQueue.value).toEqual([])
    })
    // 添加 51 个请求
    for (let i = 0; i < 51; i++) {
      enqueueOffline({ url: `/v1/test/${i}`, method: 'GET' })
    }
    expect(offlineQueue.value).toHaveLength(50)
    // 第一个被淘汰
    expect(offlineQueue.value[0].url).toBe('/v1/test/1')
  })

  it('从离线恢复到在线时应触发 flushOfflineQueue', async () => {
    const { offlineQueue, enqueueOffline } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(offlineQueue.value).toEqual([])
    })

    // 先设为离线
    if (networkChangeCallback) {
      networkChangeCallback({ networkType: 'none' })
    }

    // 加入队列
    enqueueOffline({ url: '/v1/test', method: 'POST' })

    // 恢复在线
    if (networkChangeCallback) {
      networkChangeCallback({ networkType: 'wifi' })
    }

    // 等待 flushOfflineQueue 执行
    await vi.waitFor(() => {
      expect(mockRequest).toHaveBeenCalled()
    })
  })

  it('showOfflineToast 在离线时应显示提示', async () => {
    const { showOfflineToast } = useNetworkStatus()
    await vi.waitFor(() => {
      expect(mockOnNetworkStatusChange).toHaveBeenCalled()
    })
    // 先设为离线
    if (networkChangeCallback) {
      networkChangeCallback({ networkType: 'none' })
    }
    showOfflineToast()
    expect(mockShowToast).toHaveBeenCalled()
  })
})
