/**
 * useRequest composable 单元测试
 * 覆盖请求执行、loading/error 状态、回调、自动错误提示
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock Taro
vi.mock('@tarojs/taro', () => ({
  default: {
    showToast: vi.fn(),
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

// Mock onUnmounted
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import Taro from '@tarojs/taro'
import { useRequest, usePagination } from './useRequest'

describe('useRequest', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('初始状态：data 为 null，loading 为 false，error 为 null', () => {
    const { data, loading, error } = useRequest(vi.fn())
    expect(data.value).toBeNull()
    expect(loading.value).toBe(false)
    expect(error.value).toBeNull()
  })

  it('execute 应执行函数并设置 data', async () => {
    const fn = vi.fn().mockResolvedValue({ id: 1, name: 'test' })
    const { data, loading, execute } = useRequest(fn)

    const result = await execute()
    expect(result).toEqual({ id: 1, name: 'test' })
    expect(data.value).toEqual({ id: 1, name: 'test' })
    expect(loading.value).toBe(false)
  })

  it('execute 出错时应设置 error', async () => {
    const fn = vi.fn().mockRejectedValue(new Error('网络异常'))
    const { error, loading, execute } = useRequest(fn)

    const result = await execute()
    expect(result).toBeNull()
    expect(error.value).toBeInstanceOf(Error)
    expect(error.value?.message).toBe('网络异常')
    expect(loading.value).toBe(false)
  })

  it('autoErrorToast=true 时应弹出错误提示', async () => {
    const fn = vi.fn().mockRejectedValue(new Error('网络异常'))
    const { execute } = useRequest(fn, { autoErrorToast: true })

    await execute()
    expect(Taro.showToast).toHaveBeenCalledWith({
      title: '网络异常',
      icon: 'none',
      duration: 2000,
    })
  })

  it('autoErrorToast=false 时不应弹出错误提示', async () => {
    const fn = vi.fn().mockRejectedValue(new Error('网络异常'))
    const { execute } = useRequest(fn, { autoErrorToast: false })

    await execute()
    expect(Taro.showToast).not.toHaveBeenCalled()
  })

  it('onSuccess 回调应在成功时调用', async () => {
    const fn = vi.fn().mockResolvedValue('result')
    const onSuccess = vi.fn()
    const { execute } = useRequest(fn, { onSuccess })

    await execute()
    expect(onSuccess).toHaveBeenCalledWith('result')
  })

  it('onError 回调应在失败时调用', async () => {
    const fn = vi.fn().mockRejectedValue(new Error('err'))
    const onError = vi.fn()
    const { execute } = useRequest(fn, { onError, autoErrorToast: false })

    await execute()
    expect(onError).toHaveBeenCalledWith(expect.any(Error))
  })

  it('immediate=true 时应自动执行', () => {
    const fn = vi.fn().mockResolvedValue('data')
    useRequest(fn, { immediate: true })
    expect(fn).toHaveBeenCalled()
  })

  it('immediate=false 时不应自动执行', () => {
    const fn = vi.fn().mockResolvedValue('data')
    useRequest(fn, { immediate: false })
    expect(fn).not.toHaveBeenCalled()
  })

  it('initialData 应作为 data 的初始值', () => {
    const { data } = useRequest(vi.fn(), { initialData: { a: 1 } })
    expect(data.value).toEqual({ a: 1 })
  })

  it('reset 应恢复到初始状态', async () => {
    const fn = vi.fn().mockResolvedValue('result')
    const { data, loading, error, execute, reset } = useRequest(fn, { initialData: 'initial' })

    await execute()
    expect(data.value).toBe('result')
    reset()
    expect(data.value).toBe('initial')
    expect(loading.value).toBe(false)
    expect(error.value).toBeNull()
  })
})

describe('usePagination (useRequest module)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('supports refresh and derives hasMore when the API omits it', async () => {
    const fn = vi.fn()
      .mockResolvedValueOnce({ list: ['first'], total: 2 })
      .mockResolvedValueOnce({ list: ['second'], total: 2 })
    const pagination = usePagination(fn, { pageSize: 1, immediate: false })

    await pagination.refresh()
    expect(fn).toHaveBeenCalledWith({ page: 1, pageSize: 1 })
    expect(pagination.list.value).toEqual(['first'])
    expect(pagination.hasMore.value).toBe(true)
    expect(pagination.page.value).toBe(2)

    await pagination.loadMore()
    expect(fn).toHaveBeenCalledWith({ page: 2, pageSize: 1 })
    expect(pagination.list.value).toEqual(['first', 'second'])
    expect(pagination.hasMore.value).toBe(false)
  })

  it('does not request when already loading or when there are no more results', async () => {
    let resolve: ((value: { list: number[]; total: number; hasMore: boolean }) => void) | undefined
    const fn = vi.fn(() => new Promise<{ list: number[]; total: number; hasMore: boolean }>(r => { resolve = r }))
    const pagination = usePagination(fn, { immediate: false })

    const first = pagination.loadMore()
    const second = pagination.loadMore()
    expect(fn).toHaveBeenCalledTimes(1)
    resolve?.({ list: [1], total: 1, hasMore: false })
    await Promise.all([first, second])
    await pagination.loadMore()
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('shows a fallback toast and clears loading after a failed page request', async () => {
    const fn = vi.fn().mockRejectedValue({ message: '' })
    const pagination = usePagination(fn, { immediate: false })

    await pagination.loadMore()

    expect(Taro.showToast).toHaveBeenCalledWith({ title: '加载失败', icon: 'none' })
    expect(pagination.loading.value).toBe(false)
    expect(pagination.page.value).toBe(1)
  })

  it('runs the first page immediately when requested', async () => {
    const fn = vi.fn().mockResolvedValue({ list: ['ready'], total: 1, hasMore: false })
    const pagination = usePagination(fn, { pageSize: 3, immediate: true })

    await vi.waitFor(() => expect(fn).toHaveBeenCalledWith({ page: 1, pageSize: 3 }))
    await vi.waitFor(() => expect(pagination.list.value).toEqual(['ready']))
    expect(pagination.hasMore.value).toBe(false)
  })

  // BUG-5修复回归: refresh 必须能打断 in-flight loadMore，旧页响应不得拼进新列表
  it('refresh during in-flight loadMore discards the stale page response', async () => {
    let resolvePage2!: (v: { list: number[]; total: number }) => void
    const fn = vi.fn()
      .mockResolvedValueOnce({ list: [1], total: 3 }) // refresh#1 → 第 1 页
      .mockImplementationOnce(() => new Promise((r) => { resolvePage2 = r })) // loadMore 第 2 页（阻塞）
      .mockResolvedValueOnce({ list: [1], total: 3 }) // refresh#2 → 第 1 页

    const pagination = usePagination(fn, { pageSize: 1, immediate: false })
    await pagination.refresh()
    expect(pagination.list.value).toEqual([1])
    expect(pagination.page.value).toBe(2)

    // 第 2 页 in-flight 时下拉刷新
    const morePromise = pagination.loadMore()
    await pagination.refresh()
    // 旧第 2 页响应迟到
    resolvePage2({ list: [99], total: 3 })
    await morePromise

    // 列表不得混入旧页数据，页码不得被污染
    expect(pagination.list.value).toEqual([1])
    expect(pagination.page.value).toBe(2)
  })
})
