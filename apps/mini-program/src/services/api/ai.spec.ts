/**
 * 小程序 AI API + RAG API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
  BASE_URL: 'http://localhost:8082',
}))

import { aiApi, ragApi } from './ai'

describe('AI API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getToken 应发起 GET', async () => {
    await aiApi.getToken()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/ai/token' })
  })


  it('search 应携带参数', async () => {
    await aiApi.search({ text: '查询', schoolId: 1 })
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/ai/search')
    expect(requestMock.mock.calls[0][0].params).toEqual({ text: '查询', schoolId: 1, searchWay: undefined })
  })


  it('chatStreamUrl 应返回完整 URL', () => {
    const url = aiApi.chatStreamUrl('你好')
    expect(url).toContain('/v1/ai/chat/stream')
    expect(url).toContain(encodeURIComponent('你好'))
  })
})

describe('RAG API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })




  it('chatStreamUrl 应返回完整 URL（无 schoolId）', () => {
    const url = ragApi.chatStreamUrl('问题')
    expect(url).toContain('/v1/rag/chat/stream')
    expect(url).toContain(encodeURIComponent('问题'))
  })

  it('chatStreamUrl 应返回完整 URL（有 schoolId）', () => {
    const url = ragApi.chatStreamUrl('问题', 2)
    expect(url).toContain('schoolId=2')
  })


})
