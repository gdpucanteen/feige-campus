/**
 * 数据源取数器测试（阶段四，工程手册 §6.2）。
 * 钉住：未登记 sourceId 拒绝、白名单投影（多余字段不外流）、
 * 详情上下文参数校验、游标与缓存。
 */
import { describe, expect, it, vi } from 'vitest'
import { createDataSourceFetcher, LowcodeDataSourceError, type DataSourceTransport } from './data-source-fetcher'

function fakeTransport(response: unknown): DataSourceTransport & { get: ReturnType<typeof vi.fn> } {
  return { get: vi.fn(async () => response) }
}

describe('createDataSourceFetcher', () => {
  it('未登记 sourceId（含 URL 形态）直接拒绝', async () => {
    const fetcher = createDataSourceFetcher(fakeTransport([]))
    await expect(fetcher.fetch('ds-unknown')).rejects.toMatchObject({ code: 'DATA_SOURCE_NOT_REGISTERED' })
    await expect(fetcher.fetch('https://evil.example.com/api')).rejects.toMatchObject({ code: 'DATA_SOURCE_NOT_REGISTERED' })
  })

  it('列表源：白名单投影剥离信封外与 DTO 外字段（卖家身份不外流）', async () => {
    const transport = fakeTransport({
      items: [
        {
          id: 'a1', title: '迎新晚会', state: 'PUBLISHED', endsAt: '2026-10-01T18:00:00+08:00',
          tenantId: 'tenant-a', seller: { nickname: '真实卖家' }, internalNote: 'secret',
        },
      ],
      nextCursor: 'cur-2', hasMore: true,
    })
    const fetcher = createDataSourceFetcher(transport)
    const page = await fetcher.fetch('ds-activity-list', { limit: 10 })
    expect(transport.get).toHaveBeenCalledWith('/api/v2/activities', { cursor: undefined, limit: 10 })
    expect(page.items[0]).toEqual({
      id: 'a1', title: '迎新晚会', state: 'PUBLISHED', endsAt: '2026-10-01T18:00:00+08:00', tenantId: 'tenant-a',
    })
    expect(page.items[0].seller).toBeUndefined()
    expect(page.items[0].internalNote).toBeUndefined()
    expect(page.nextCursor).toBe('cur-2')
    expect(page.hasMore).toBe(true)
  })

  it('详情源：上下文参数缺失/不合法拒绝，合法时替换占位并单条包装', async () => {
    const transport = fakeTransport({ id: 'L1', title: '自行车', priceAmountMinor: 12900, seller: { nickname: 'x' } })
    const fetcher = createDataSourceFetcher(transport)

    await expect(fetcher.fetch('ds-product-summary')).rejects.toMatchObject({ code: 'CONTEXT_PARAM_INVALID' })
    await expect(
      fetcher.fetch('ds-product-summary', { context: { listingId: '../etc/passwd' } }),
    ).rejects.toMatchObject({ code: 'CONTEXT_PARAM_INVALID' })

    const page = await fetcher.fetch('ds-product-summary', { context: { listingId: '0197-listing-01' } })
    expect(transport.get).toHaveBeenLastCalledWith('/api/v2/secondhand/listings/0197-listing-01', { cursor: undefined, limit: undefined })
    expect(page.items).toHaveLength(1)
    expect(page.items[0]).toEqual({ id: 'L1', title: '自行车', priceAmountMinor: 12900 })
    expect(page.hasMore).toBe(false)
  })

  it('搜索源：q 作为 query 下发并参与缓存键，换关键词不能命中上一页', async () => {
    const transport = fakeTransport({ items: [{ id: 'c1', title: '迎新晚会', seller: { nickname: 'x' } }], nextCursor: null, hasMore: false })
    const fetcher = createDataSourceFetcher(transport)
    await fetcher.fetch('ds-search-contents', { context: { q: '迎新' }, limit: 10 })
    await fetcher.fetch('ds-search-contents', { context: { q: '晚会' }, limit: 10 })
    expect(transport.get).toHaveBeenNthCalledWith(1, '/api/v2/search/contents', { cursor: undefined, limit: 10, q: '迎新' })
    expect(transport.get).toHaveBeenNthCalledWith(2, '/api/v2/search/contents', { cursor: undefined, limit: 10, q: '晚会' })
    const page = await fetcher.fetch('ds-search-contents', { context: { q: '迎新' }, limit: 10 })
    expect(transport.get).toHaveBeenCalledTimes(2)
    expect(page.items[0]).toEqual({ id: 'c1', title: '迎新晚会' })
  })

  it('搜索源：空关键词直接返回空页不发请求，超长关键词按契约拒绝', async () => {
    const transport = fakeTransport({ items: [{ id: 'c1' }] })
    const fetcher = createDataSourceFetcher(transport)
    const empty = await fetcher.fetch('ds-search-contents', { context: { q: '   ' } })
    expect(empty).toEqual({ items: [], nextCursor: null, hasMore: false })
    expect(transport.get).not.toHaveBeenCalled()
    await expect(
      fetcher.fetch('ds-search-contents', { context: { q: 'x'.repeat(65) } }),
    ).rejects.toMatchObject({ code: 'CONTEXT_PARAM_INVALID' })
  })

  it('聚合搜索：同一表单 q 按数据源映射成 query / keyword，缓存键按实际参数名区分', async () => {
    const transport = fakeTransport({ items: [{ userId: 'u1', handle: '同学' }], nextCursor: null, hasMore: false })
    const fetcher = createDataSourceFetcher(transport)
    await fetcher.fetch('ds-search-users', { context: { q: '同学' }, limit: 10 })
    await fetcher.fetch('ds-search-goods', { context: { q: '同学' }, limit: 10 })
    expect(transport.get).toHaveBeenNthCalledWith(1, '/api/v2/users', { cursor: undefined, limit: 10, query: '同学' })
    expect(transport.get).toHaveBeenNthCalledWith(2, '/api/v2/secondhand/listings', { cursor: undefined, limit: 10, keyword: '同学' })
    expect(transport.get).toHaveBeenCalledTimes(2)
  })

  it('cacheSeconds 内复用缓存，之后重新取数', async () => {
    let clock = 1_000_000
    const transport = fakeTransport({ items: [{ id: 'a1', title: 'x' }], nextCursor: null, hasMore: false })
    const fetcher = createDataSourceFetcher(transport, { now: () => clock })
    await fetcher.fetch('ds-activity-list')
    await fetcher.fetch('ds-activity-list')
    expect(transport.get).toHaveBeenCalledTimes(1)
    clock += 31_000
    await fetcher.fetch('ds-activity-list')
    expect(transport.get).toHaveBeenCalledTimes(2)
  })

  it('游标透传到查询串并参与缓存键', async () => {
    const transport = fakeTransport({ items: [], nextCursor: null, hasMore: false })
    const fetcher = createDataSourceFetcher(transport)
    await fetcher.fetch('ds-activity-list', { cursor: 'c1' })
    await fetcher.fetch('ds-activity-list', { cursor: 'c2' })
    expect(transport.get).toHaveBeenNthCalledWith(1, '/api/v2/activities', { cursor: 'c1', limit: undefined })
    expect(transport.get).toHaveBeenNthCalledWith(2, '/api/v2/activities', { cursor: 'c2', limit: undefined })
  })

  it('limit 参与缓存键：先取 10 条再取 20 条不得命中旧页', async () => {
    const transport = fakeTransport({ items: [{ id: 'a1', title: 'x' }], nextCursor: null, hasMore: false })
    const fetcher = createDataSourceFetcher(transport)
    await fetcher.fetch('ds-activity-list', { limit: 10 })
    await fetcher.fetch('ds-activity-list', { limit: 20 })
    expect(transport.get).toHaveBeenNthCalledWith(1, '/api/v2/activities', { cursor: undefined, limit: 10 })
    expect(transport.get).toHaveBeenNthCalledWith(2, '/api/v2/activities', { cursor: undefined, limit: 20 })
  })

  it('同参数并发取数只发一次请求（在途单飞）', async () => {
    let release: ((value: unknown) => void) | undefined
    const transport: DataSourceTransport = {
      get: vi.fn(() => new Promise<unknown>((resolve) => { release = resolve })),
    }
    const fetcher = createDataSourceFetcher(transport)
    const first = fetcher.fetch('ds-activity-list', { limit: 10 })
    const second = fetcher.fetch('ds-activity-list', { limit: 10 })
    expect(transport.get).toHaveBeenCalledTimes(1)
    release?.({ items: [{ id: 'a1', title: 'x' }], nextCursor: null, hasMore: false })
    const [a, b] = await Promise.all([first, second])
    expect(a.items).toEqual(b.items)
    expect(transport.get).toHaveBeenCalledTimes(1)
  })

  it('在途请求失败后释放登记：下一次取数会重试而不是复用 rejected Promise', async () => {
    const transport: DataSourceTransport = {
      get: vi.fn()
        .mockRejectedValueOnce(new Error('network down'))
        .mockResolvedValueOnce({ items: [{ id: 'a1', title: 'x' }], nextCursor: null, hasMore: false }),
    }
    const fetcher = createDataSourceFetcher(transport)
    await expect(fetcher.fetch('ds-activity-list')).rejects.toThrow('network down')
    const page = await fetcher.fetch('ds-activity-list')
    expect(page.items).toHaveLength(1)
    expect(transport.get).toHaveBeenCalledTimes(2)
  })

  it('钱包 404 是“未建档的空账户”，按空页返回且不进入失败态', async () => {
    const transport: DataSourceTransport = {
      get: vi.fn(async () => {
        throw Object.assign(new Error('wallet account not opened'), { httpStatus: 404 })
      }),
    }
    const fetcher = createDataSourceFetcher(transport)
    await expect(fetcher.fetch('ds-wallet')).resolves.toEqual({ items: [], nextCursor: null, hasMore: false })
  })

  it('骑手档案 404（尚无档案行）与钱包同口径，按空页返回', async () => {
    const transport: DataSourceTransport = {
      get: vi.fn(async () => {
        throw Object.assign(new Error('rider profile not found'), { httpStatus: 404 })
      }),
    }
    const fetcher = createDataSourceFetcher(transport)
    await expect(fetcher.fetch('ds-rider-profile')).resolves.toEqual({ items: [], nextCursor: null, hasMore: false })
  })

  it('钱包 500 不被空态吞掉，仍抛错交给页面降级', async () => {
    const transport: DataSourceTransport = {
      get: vi.fn(async () => {
        throw Object.assign(new Error('wallet unavailable'), { httpStatus: 500 })
      }),
    }
    const fetcher = createDataSourceFetcher(transport)
    await expect(fetcher.fetch('ds-wallet')).rejects.toThrow('wallet unavailable')
  })

  it('点号字段还原成嵌套结构：rider.handle 落到 item.rider.handle，未登记的同层字段仍被剥离', async () => {
    const transport = fakeTransport({
      items: [{
        id: 'e1',
        state: 'ACCEPTED',
        publisher: { handle: '发布者', phone: '13800000000' },
        rider: { handle: '骑手', userId: 'u-rider' },
        source: { kind: 'ACTIVITY', sourceOrderId: 'o-1', channel: 'secret' },
        tenantId: 'tenant-a',
      }],
      nextCursor: null,
      hasMore: false,
    })
    const fetcher = createDataSourceFetcher(transport)
    const page = await fetcher.fetch('ds-errand-orders', { context: { role: 'PUBLISHER' }, limit: 10 })
    const item = page.items[0] as Record<string, Record<string, unknown>>
    expect(item.publisher).toEqual({ handle: '发布者' })
    expect(item.rider).toEqual({ handle: '骑手' })
    expect(item.source).toEqual({ kind: 'ACTIVITY', sourceOrderId: 'o-1' })
    expect(item.publisher?.phone).toBeUndefined()
    expect(item.rider?.userId).toBeUndefined()
    expect(item.source?.channel).toBeUndefined()
    expect(item.tenantId).toBeUndefined()
  })

  it('错误类型可辨识', () => {
    const error = new LowcodeDataSourceError('DATA_SOURCE_NOT_REGISTERED', 'x')
    expect(error.name).toBe('LowcodeDataSourceError')
    expect(error.code).toBe('DATA_SOURCE_NOT_REGISTERED')
  })
})
