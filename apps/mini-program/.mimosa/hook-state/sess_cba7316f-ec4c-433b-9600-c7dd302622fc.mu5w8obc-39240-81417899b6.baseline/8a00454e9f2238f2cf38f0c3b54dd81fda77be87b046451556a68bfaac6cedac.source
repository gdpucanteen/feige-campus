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

import { aiApi, aiChatApi, ragApi } from './ai'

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

// ==================== AI 会话持久化 API（P0-1/P0-2） ====================
describe('AI Chat Session API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('listSessions 应 GET 分页参数', async () => {
    await aiChatApi.listSessions(2, 10)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/ai/chat/sessions',
      params: { page: 2, pageSize: 10 },
    })
  })

  it('listSessions 应有默认分页参数', async () => {
    await aiChatApi.listSessions()
    expect(requestMock.mock.calls[0][0].params).toEqual({ page: 1, pageSize: 20 })
  })

  it('createSession 应 POST（无 title 发空 body）', async () => {
    await aiChatApi.createSession()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/ai/chat/sessions',
      method: 'POST',
      data: {},
    })
  })

  it('createSession 应携带 title', async () => {
    await aiChatApi.createSession('备考规划')
    expect(requestMock.mock.calls[0][0].data).toEqual({ title: '备考规划' })
  })

  it('listMessages 应 GET 会话消息路径', async () => {
    await aiChatApi.listMessages('s123')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/ai/chat/sessions/s123/messages' })
  })

  it('deleteSession 应 DELETE 会话路径', async () => {
    await aiChatApi.deleteSession('s123')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/ai/chat/sessions/s123',
      method: 'DELETE',
    })
  })

  it('chatStreamUrl 不带 sessionId 时与旧契约一致', () => {
    const url = aiChatApi.chatStreamUrl('你好')
    expect(url).toContain('/v1/ai/chat/stream')
    expect(url).toContain(encodeURIComponent('你好'))
    expect(url).not.toContain('sessionId')
  })

  it('chatStreamUrl 带 sessionId 时拼接参数并转义', () => {
    const url = aiChatApi.chatStreamUrl('你好', 's/1&id=x')
    expect(url).toContain(`sessionId=${encodeURIComponent('s/1&id=x')}`)
  })
})
