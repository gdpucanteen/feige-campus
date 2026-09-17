/**
 * 小程序 Search API 单元测试
 * 覆盖内容搜索、搜索历史、联想建议、热门关键词
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { searchApi } from './search'

describe('Search API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('content 应携带搜索参数', async () => {
    await searchApi.content({ keyword: '测试', page: 1, pageSize: 10 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/content',
      params: { keyword: '测试', page: 1, pageSize: 10 },
    })
  })

  it('userContent 应携带用户内容搜索参数', async () => {
    await searchApi.userContent({ userId: 'u001', keyword: '动态' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/user-content',
      params: { userId: 'u001', keyword: '动态' },
    })
  })

  it('history 应发起搜索历史查询', async () => {
    await searchApi.history({ page: 1 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/history',
      params: { page: 1 },
    })
  })

  it('suggest 应将 keyword 映射为 prefix 参数', async () => {
    await searchApi.suggest('关键词')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/suggest',
      params: { prefix: '关键词' },
    })
  })

  it('suggest 空字符串也应传递 prefix', async () => {
    await searchApi.suggest('')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/suggest',
      params: { prefix: '' },
    })
  })

  it('hotKeywords 应在无 schoolId 时 params 为 undefined', async () => {
    await searchApi.hotKeywords()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/hot-keywords',
      params: undefined,
    })
  })

  it('hotKeywords 应在传 schoolId 时携带参数', async () => {
    await searchApi.hotKeywords(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/search/hot-keywords',
      params: { schoolId: 1 },
    })
  })
})
