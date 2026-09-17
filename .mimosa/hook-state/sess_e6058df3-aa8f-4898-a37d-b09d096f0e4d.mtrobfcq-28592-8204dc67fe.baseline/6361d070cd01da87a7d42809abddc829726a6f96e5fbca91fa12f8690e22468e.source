/**
 * usePagination.ts (standalone) 单元测试
 * 覆盖: loadFirst, loadMore, refresh, reset, 竞态条件, 错误处理
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { usePagination } from './usePagination'

describe('usePagination (standalone)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('初始状态', () => {
    const { list, loading, loadingMore, page, hasMore, total, error, pageSize } =
      usePagination({ fetchFn: vi.fn() })
    expect(list.value).toEqual([])
    expect(loading.value).toBe(false)
    expect(loadingMore.value).toBe(false)
    expect(page.value).toBe(1)
    expect(hasMore.value).toBe(true)
    expect(total.value).toBe(0)
    expect(error.value).toBeNull()
    expect(pageSize).toBe(10)
  })

  it('自定义 pageSize 和 initialPage', () => {
    const { page, pageSize } = usePagination({
      fetchFn: vi.fn(),
      pageSize: 20,
      initialPage: 3,
    })
    expect(page.value).toBe(3)
    expect(pageSize).toBe(20)
  })

  it('loadFirst 应加载第一页数据', async () => {
    const fetchFn = vi.fn().mockResolvedValue({ list: ['a', 'b'], hasMore: true, total: 10 })
    const { list, loading, page, hasMore, total, loadFirst } = usePagination({ fetchFn })
    await loadFirst()
    expect(list.value).toEqual(['a', 'b'])
    expect(loading.value).toBe(false)
    expect(page.value).toBe(1)
    expect(hasMore.value).toBe(true)
    expect(total.value).toBe(10)
    expect(fetchFn).toHaveBeenCalledWith(1, 10)
  })

  it('loadMore 应加载下一页并追加', async () => {
    const fetchFn = vi.fn()
      .mockResolvedValueOnce({ list: ['a'], hasMore: true, total: 5 })
      .mockResolvedValueOnce({ list: ['b'], hasMore: true, total: 5 })
    const { list, page, loadFirst, loadMore } = usePagination({ fetchFn })
    await loadFirst()
    await loadMore()
    expect(list.value).toEqual(['a', 'b'])
    expect(page.value).toBe(2)
    expect(fetchFn).toHaveBeenNthCalledWith(2, 2, 10)
  })

  it('hasMore=false 时 loadMore 不应执行', async () => {
    const fetchFn = vi.fn().mockResolvedValue({ list: ['a'], hasMore: false, total: 1 })
    const { loadFirst, loadMore } = usePagination({ fetchFn })
    await loadFirst()
    await loadMore()
    expect(fetchFn).toHaveBeenCalledTimes(1)
  })

  it('loading 中 loadMore 不应重复执行', async () => {
    const fetchFn = vi.fn(() => new Promise<{ list: string[]; hasMore: boolean }>(() => { /* never resolves */ }))
    const { loadFirst, loadMore } = usePagination({ fetchFn })
    void loadFirst()
    await loadMore() // loading=true, 不应执行
    expect(fetchFn).toHaveBeenCalledTimes(1)
    // fetchFn 不会 resolve, 无需 await
  })

  it('loadingMore 中 loadMore 不应重复执行', async () => {
    const fetchFn = vi.fn()
      .mockResolvedValueOnce({ list: ['a'], hasMore: true, total: 5 })
      .mockResolvedValueOnce(() => new Promise<{ list: string[]; hasMore: boolean }>(() => { /* never resolves */ }))
    const { loadFirst, loadMore } = usePagination({ fetchFn })
    await loadFirst()
    void loadMore() // loadingMore=true
    await loadMore() // 不应执行
    expect(fetchFn).toHaveBeenCalledTimes(2)
    // loadMore 不会 resolve, 不 await
  })

  it('loadFirst 出错应设置 error 并清空列表', async () => {
    const fetchFn = vi.fn().mockRejectedValue(new Error('网络错误'))
    const { list, error, loadFirst } = usePagination({ fetchFn })
    await loadFirst()
    expect(list.value).toEqual([])
    expect(error.value).toBe('网络错误')
  })

  it('loadMore 出错应设置 error', async () => {
    const fetchFn = vi.fn()
      .mockResolvedValueOnce({ list: ['a'], hasMore: true, total: 5 })
      .mockRejectedValueOnce(new Error('加载失败'))
    const { error, loadFirst, loadMore } = usePagination({ fetchFn })
    await loadFirst()
    await loadMore()
    expect(error.value).toBe('加载失败')
  })

  it('reset 应恢复到初始状态', async () => {
    const fetchFn = vi.fn().mockResolvedValue({ list: ['a'], hasMore: true, total: 5 })
    const { list, page, total, loadFirst, reset } = usePagination({
      fetchFn,
      initialPage: 2,
    })
    await loadFirst()
    reset()
    expect(list.value).toEqual([])
    expect(page.value).toBe(2)
    expect(total.value).toBe(0)
  })

  it('refresh 应等同于 loadFirst', async () => {
    const fetchFn = vi.fn().mockResolvedValue({ list: ['a'], hasMore: true, total: 1 })
    const { list, refresh } = usePagination({ fetchFn })
    await refresh()
    expect(list.value).toEqual(['a'])
    expect(fetchFn).toHaveBeenCalledWith(1, 10)
  })

  it('loadFirst 竞态条件: 新请求发出后旧请求结果应被丢弃', async () => {
    let resolveFirst: (v: { list: string[]; hasMore: boolean; total?: number }) => void
    let resolveSecond: (v: { list: string[]; hasMore: boolean; total?: number }) => void
    const fetchFn = vi.fn()
      .mockReturnValueOnce(new Promise((r) => { resolveFirst = r }))
      .mockReturnValueOnce(new Promise((r) => { resolveSecond = r }))

    const { list, loadFirst } = usePagination({ fetchFn })
    const p1 = loadFirst()
    const p2 = loadFirst()

    // 先 resolve 第二个请求（新请求）
    resolveSecond!({ list: ['new'], hasMore: true, total: 1 })
    await p2

    // 后 resolve 第一个请求（旧请求）— 应被丢弃
    resolveFirst!({ list: ['old'], hasMore: false, total: 0 })
    await p1

    // list 应为 'new'，旧请求结果被丢弃
    expect(list.value).toEqual(['new'])
  })

  it('无 total 字段时用 list.length 代替', async () => {
    const fetchFn = vi.fn().mockResolvedValue({ list: ['a', 'b', 'c'], hasMore: true })
    const { total, loadFirst } = usePagination({ fetchFn })
    await loadFirst()
    expect(total.value).toBe(3)
  })
})
