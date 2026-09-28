/**
 * 列表状态机的钉子：五态怎么流转、翻页游标怎么带、本地筛选必须带说明。
 *
 * 页面族的"加载/空/错误/正常/提交中"全部由这里实现，所以这里的每个断言都对应
 * 一个真实会在管理端出现的场景（错误态清空列表 vs 追加失败保留列表，就是两种处置）。
 */
import { describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import type { CursorPage } from '../../api/client'
import { V2ApiError } from '../../api/client'
import { useCursorList } from './useCursorList'

type Row = { id: string; state: string }

function page(items: Row[], nextCursor: string | null = null, hasMore = nextCursor !== null): CursorPage<Row> {
  return { items, nextCursor, hasMore }
}

function notFound(): V2ApiError {
  return new V2ApiError({
    code: 'RESOURCE_NOT_FOUND', number: 40_400, httpStatus: 404, message: '没有可见记录',
    traceId: 'tr-2', retryable: false, details: {}, envelope: true,
  })
}

describe('useCursorList', () => {
  it('首屏成功：查询串带上过滤条件与 limit，无游标即第一页', async () => {
    const fetchPage = vi.fn().mockResolvedValue(page([{ id: 'a', state: 'PUBLISHED' }]))
    const list = useCursorList<Row, { state?: string }>({
      fetchPage,
      filter: () => ({ state: 'PUBLISHED' }),
    })
    await list.reload()
    expect(fetchPage).toHaveBeenCalledWith({ state: 'PUBLISHED', limit: 20 })
    expect(list.phase.value).toBe('success')
    expect(list.rows.value).toHaveLength(1)
    expect(list.hasMore.value).toBe(false)
  })

  it('空列表落 empty 而不是 success（空态与正常态必须可分辨）', async () => {
    const list = useCursorList<Row, Record<string, never>>({
      fetchPage: async () => page([]),
      filter: () => ({}),
    })
    await list.reload()
    expect(list.phase.value).toBe('empty')
  })

  it('读取失败进 error 并给出带码的一句话，清空旧行', async () => {
    const list = useCursorList<Row, Record<string, never>>({
      fetchPage: async () => {
        throw notFound()
      },
      filter: () => ({}),
    })
    await list.reload()
    expect(list.phase.value).toBe('error')
    expect(list.errorText.value).toContain('RESOURCE_NOT_FOUND')
    expect(list.rows.value).toEqual([])
  })

  it('加载更多：带上一页游标并追加，取完即关掉 hasMore', async () => {
    const fetchPage = vi.fn()
      .mockResolvedValueOnce(page([{ id: 'a', state: 'PUBLISHED' }], 'cursor-1'))
      .mockResolvedValueOnce(page([{ id: 'b', state: 'FOLDED' }]))
    const list = useCursorList<Row, Record<string, never>>({ fetchPage, filter: () => ({}) })
    await list.reload()
    expect(list.hasMore.value).toBe(true)
    await list.loadMore()
    expect(fetchPage).toHaveBeenLastCalledWith({ limit: 20, cursor: 'cursor-1' })
    expect(list.rows.value.map((row) => row.id)).toEqual(['a', 'b'])
    expect(list.hasMore.value).toBe(false)
    expect(list.phase.value).toBe('success')
  })

  it('追加失败保留已展示的行，只在错误位提示（清空等于把管理员已经看到的证据弄丢）', async () => {
    const fetchPage = vi.fn()
      .mockResolvedValueOnce(page([{ id: 'a', state: 'PUBLISHED' }], 'cursor-1'))
      .mockRejectedValueOnce(notFound())
    const list = useCursorList<Row, Record<string, never>>({ fetchPage, filter: () => ({}) })
    await list.reload()
    await list.loadMore()
    expect(list.rows.value).toHaveLength(1)
    expect(list.phase.value).toBe('success')
    expect(list.errorText.value).toContain('RESOURCE_NOT_FOUND')
  })

  it('本地筛选：结果只覆盖已加载行，且必须把这句话显示出来', async () => {
    // 条件必须是响应式：filter() 同时被 rows 这个 computed 调用，读普通变量不会重算。
    const stateFilter = ref('FOLDED')
    const list = useCursorList<Row, { state: string }>({
      fetchPage: async () => page([
        { id: 'a', state: 'PUBLISHED' },
        { id: 'b', state: 'FOLDED' },
      ]),
      filter: () => ({ state: stateFilter.value }),
      local: (row, filter) => filter.state === '' || row.state === filter.state,
      localLabel: '本地筛选：状态',
    })
    await list.reload()
    expect(list.rows.value.map((row) => row.id)).toEqual(['b'])
    expect(list.localNote.value).toBe('本地筛选：状态（已加载 2 行，命中 1 行）')
    stateFilter.value = ''
    expect(list.localNote.value).toBe('本地筛选：状态（已加载 2 行，命中 2 行）')
  })

  it('本地筛选首屏无命中但服务端仍有下一页时，保留加载更多入口并可命中后续页面', async () => {
    const stateFilter = ref('MATCH')
    const fetchPage = vi.fn()
      .mockResolvedValueOnce(page([{ id: 'a', state: 'OTHER' }], 'cursor-1'))
      .mockResolvedValueOnce(page([{ id: 'b', state: 'MATCH' }]))
    const list = useCursorList<Row, { state: string }>({
      fetchPage,
      filter: () => ({ state: stateFilter.value }),
      local: (row, filter) => row.state === filter.state,
      localLabel: '本地筛选：状态',
    })

    await list.reload()
    expect(list.rows.value).toEqual([])
    expect(list.phase.value).toBe('success')
    expect(list.hasMore.value).toBe(true)

    await list.loadMore()
    expect(list.rows.value.map((row) => row.id)).toEqual(['b'])
    expect(list.phase.value).toBe('success')
  })

  it('没有说明就不允许启用本地筛选：构造期直接拦下', () => {
    expect(() => useCursorList<Row, Record<string, never>>({
      fetchPage: async () => page([]),
      filter: () => ({}),
      local: () => true,
    })).toThrow(/localLabel/)
  })

  it('动作期把页面按住：submitting → 成功后按列表有无回落', async () => {
    const list = useCursorList<Row, Record<string, never>>({
      fetchPage: async () => page([{ id: 'a', state: 'PUBLISHED' }]),
      filter: () => ({}),
    })
    await list.reload()
    let observed: string | undefined
    const result = await list.runAction(async () => {
      observed = list.phase.value
      return 'receipt'
    })
    expect(observed).toBe('submitting')
    expect(result).toEqual({ ok: true, value: 'receipt' })
    expect(list.phase.value).toBe('success')
    expect(list.busy.value).toBe(false)
  })

  it('动作失败自动回落相位，绝不把页面留在 submitting（按钮永久禁用就是事故）', async () => {
    const list = useCursorList<Row, Record<string, never>>({
      fetchPage: async () => page([]),
      filter: () => ({}),
    })
    await list.reload()
    expect(list.phase.value).toBe('empty')
    const result = await list.runAction<string>(async () => {
      throw notFound()
    })
    expect(result.ok).toBe(false)
    expect(list.phase.value).toBe('empty')
  })

  it('没有游标时 loadMore 不发请求（防把第一页当下一页重复追加）', async () => {
    const fetchPage = vi.fn().mockResolvedValue(page([{ id: 'a', state: 'PUBLISHED' }]))
    const list = useCursorList<Row, Record<string, never>>({ fetchPage, filter: () => ({}) })
    await list.reload()
    fetchPage.mockClear()
    await list.loadMore()
    expect(fetchPage).not.toHaveBeenCalled()
  })
})
