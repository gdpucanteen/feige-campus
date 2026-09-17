/**
 * usePagination composable 单元测试
 * 覆盖首页加载、加载更多、刷新、重置、错误处理
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock onUnmounted
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import { usePagination } from './usePagination'

describe('usePagination', () => {
  const mockFetchFn = vi.fn()

  beforeEach(() => {
    mockFetchFn.mockReset()
  })

  it('loadFirst 应重置到第一页并加载数据', async () => {
    mockFetchFn.mockResolvedValue({ list: [1, 2, 3], hasMore: true, total: 10 })
    const { list, loading, page, hasMore, total, loadFirst } = usePagination({
      fetchFn: mockFetchFn,
      pageSize: 10,
    })

    await loadFirst()
    expect(list.value).toEqual([1, 2, 3])
    expect(loading.value).toBe(false)
    expect(page.value).toBe(1)
    expect(hasMore.value).toBe(true)
    expect(total.value).toBe(10)
  })

  it('loadMore 应加载下一页并追加到列表', async () => {
    mockFetchFn.mockResolvedValue({ list: [1, 2, 3], hasMore: true, total: 10 })
    const { list, page, loadFirst, loadMore } = usePagination({
      fetchFn: mockFetchFn,
      pageSize: 10,
    })

    await loadFirst()
    mockFetchFn.mockResolvedValue({ list: [4, 5, 6], hasMore: false, total: 6 })
    await loadMore()

    expect(list.value).toEqual([1, 2, 3, 4, 5, 6])
    expect(page.value).toBe(2)
  })

  it('hasMore 为 false 时 loadMore 不应执行', async () => {
    mockFetchFn.mockResolvedValue({ list: [1], hasMore: false, total: 1 })
    const { loadFirst, loadMore } = usePagination({ fetchFn: mockFetchFn })

    await loadFirst()
    await loadMore()
    expect(mockFetchFn).toHaveBeenCalledTimes(1)
  })

  it('loading 中 loadMore 不应重复执行', async () => {
    mockFetchFn.mockResolvedValue({ list: [1], hasMore: true, total: 10 })
    const { loadFirst, loadMore } = usePagination({ fetchFn: mockFetchFn })

    await loadFirst()
    // 同时调用两次 loadMore
    const p1 = loadMore()
    const p2 = loadMore()
    await Promise.all([p1, p2])
    // 第二次 loadMore 应被 loading 标记拦截
    expect(mockFetchFn).toHaveBeenCalledTimes(2) // loadFirst + 1次 loadMore
  })

  it('loadFirst 出错时应设置 error 并清空列表', async () => {
    mockFetchFn.mockRejectedValue(new Error('网络错误'))
    const { list, error, loadFirst } = usePagination({ fetchFn: mockFetchFn })

    await loadFirst()
    expect(list.value).toEqual([])
    expect(error.value).toBe('网络错误')
  })

  it('loadMore 出错时应设置 error', async () => {
    mockFetchFn.mockResolvedValueOnce({ list: [1, 2], hasMore: true, total: 10 })
    mockFetchFn.mockRejectedValueOnce(new Error('加载失败'))
    const { error, loadFirst, loadMore } = usePagination({ fetchFn: mockFetchFn })

    await loadFirst()
    await loadMore()
    expect(error.value).toBe('加载失败')
  })

  it('reset 应恢复到初始状态', async () => {
    mockFetchFn.mockResolvedValue({ list: [1, 2, 3], hasMore: true, total: 10 })
    const { list, page, total, loadFirst, reset } = usePagination({ fetchFn: mockFetchFn })

    await loadFirst()
    reset()
    expect(list.value).toEqual([])
    expect(page.value).toBe(1)
    expect(total.value).toBe(0)
  })

  it('应使用默认 pageSize 10', () => {
    const { pageSize } = usePagination({ fetchFn: mockFetchFn })
    expect(pageSize).toBe(10)
  })

  it('应支持自定义 pageSize 和 initialPage', () => {
    const { pageSize, page } = usePagination({
      fetchFn: mockFetchFn,
      pageSize: 20,
      initialPage: 2,
    })
    expect(pageSize).toBe(20)
    expect(page.value).toBe(2)
  })

  it('refresh 应等同于 loadFirst', async () => {
    mockFetchFn.mockResolvedValue({ list: [1], hasMore: true, total: 1 })
    const { refresh } = usePagination({ fetchFn: mockFetchFn })
    await refresh()
    expect(mockFetchFn).toHaveBeenCalledWith(1, 10)
  })
})
