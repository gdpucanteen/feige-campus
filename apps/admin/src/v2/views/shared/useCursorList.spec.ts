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

  // ---------------------------------------------------------------- 竞态（请求代次保护）
  // 这一组是 P1-1 的钉子：原先 loadMore 无条件把旧条件那一页追加到新结果尾部、并覆盖游标。
  // 11 个列表页的筛选控件都没绑 busy，所以"点加载更多 → 慢网里改筛选"在管理端真实可达。

  it('竞态：loadMore 在途时改筛选触发 reload —— 旧条件那一页必须丢弃，不混入新行、不回写旧游标', async () => {
    const stateFilter = ref('A')
    let looseMore: ((value: CursorPage<Row>) => void) | undefined
    const fetchPage = vi.fn()
      .mockImplementationOnce(async () => page([{ id: 'a1', state: 'A' }], 'cursor-A'))
      // 在途的 loadMore：挂起，稍后才回一页"旧条件"的行
      .mockImplementationOnce(() => new Promise<CursorPage<Row>>((resolve) => { looseMore = resolve }))
      // 改筛选后的 reload：新条件是 B
      .mockImplementationOnce(async () => page([{ id: 'b1', state: 'B' }], 'cursor-B'))
    const list = useCursorList<Row, { state: string }>({ fetchPage, filter: () => ({ state: stateFilter.value }) })

    await list.reload()
    expect(list.nextCursor.value).toBe('cursor-A')

    const more = list.loadMore()          // ① 在途
    stateFilter.value = 'B'
    await list.reload()                    // ② 新条件落地
    expect(list.rows.value.map((row) => row.id)).toEqual(['b1'])

    looseMore?.(page([{ id: 'a2', state: 'A' }], 'cursor-A2'))  // ③ 迟到的旧页
    await more

    // 关键三条：不混入旧行、游标不被旧条件覆盖、加载态不卡住
    expect(list.rows.value.map((row) => row.id)).toEqual(['b1'])
    expect(list.nextCursor.value).toBe('cursor-B')
    expect(list.loadingMore.value).toBe(false)
  })

  it('竞态：连续两次 reload，先发的后回 —— 不得覆盖后发的结果（列表页改两个筛选框就会触发）', async () => {
    let looseFirst: ((value: CursorPage<Row>) => void) | undefined
    let call = 0
    const fetchPage = vi.fn().mockImplementation(() => {
      call += 1
      if (call === 1) return new Promise<CursorPage<Row>>((resolve) => { looseFirst = resolve })
      return Promise.resolve(page([{ id: 'second', state: 'S' }], 'cursor-2'))
    })
    const list = useCursorList<Row, Record<string, never>>({ fetchPage, filter: () => ({}) })

    const first = list.reload()            // ① 挂起
    await list.reload()                    // ② 后发先回
    expect(list.rows.value.map((row) => row.id)).toEqual(['second'])

    looseFirst?.(page([{ id: 'first', state: 'F' }], 'cursor-1'))  // ③ 先发的迟到
    await first

    expect(list.rows.value.map((row) => row.id)).toEqual(['second'])
    expect(list.nextCursor.value).toBe('cursor-2')
  })

  it('竞态：被 reload 作废的旧 loadMore 抛错，不得把列表打成 error（旧条件的失败与新列表无关）', async () => {
    const stateFilter = ref('A')
    let rejectMore: ((cause: unknown) => void) | undefined
    const fetchPage = vi.fn()
      .mockImplementationOnce(async () => page([{ id: 'a1', state: 'A' }], 'cursor-A'))
      .mockImplementationOnce(() => new Promise<CursorPage<Row>>((_resolve, reject) => { rejectMore = reject }))
      .mockImplementationOnce(async () => page([{ id: 'b1', state: 'B' }], 'cursor-B'))
    const list = useCursorList<Row, { state: string }>({ fetchPage, filter: () => ({ state: stateFilter.value }) })

    await list.reload()
    const more = list.loadMore()
    stateFilter.value = 'B'
    await list.reload()

    rejectMore?.(notFound())               // 旧页失败
    await more

    expect(list.phase.value).toBe('success')
    expect(list.errorText.value).toBe('')
    expect(list.rows.value.map((row) => row.id)).toEqual(['b1'])
  })
})
