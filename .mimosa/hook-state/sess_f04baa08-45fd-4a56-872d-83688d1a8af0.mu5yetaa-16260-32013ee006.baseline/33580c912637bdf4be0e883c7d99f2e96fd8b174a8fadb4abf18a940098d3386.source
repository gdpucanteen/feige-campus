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

  it('rechargeToken 应发起 POST', async () => {
    await aiApi.rechargeToken(100, 'ORD001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/ai/token/recharge',
      method: 'POST',
      params: { amount: 100, orderNum: 'ORD001' },
    })
  })

  it('search 应携带参数', async () => {
    await aiApi.search({ text: '查询', schoolId: 1 })
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/ai/search')
    expect(requestMock.mock.calls[0][0].params).toEqual({ text: '查询', schoolId: 1, searchWay: undefined })
  })

  it('agentInfo 应发起 GET', async () => {
    await aiApi.agentInfo()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/ai/agent/info' })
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

  it('uploadKnowledge 应发起 POST', async () => {
    await ragApi.uploadKnowledge(1, '2024-01-01', '2024-12-31')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rag/knowledge/upload',
      method: 'POST',
      params: { schoolId: 1, startTime: '2024-01-01', endTime: '2024-12-31' },
    })
  })

  it('cleanupDataset 应发起 POST', async () => {
    await ragApi.cleanupDataset(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rag/dataset/cleanup',
      method: 'POST',
      params: { schoolId: 1 },
    })
  })

  it('datasets 应发起 GET', async () => {
    await ragApi.datasets({ page: 1, pageSize: 10 })
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/rag/datasets')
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

  it('schoolConfig 应携带 schoolId', async () => {
    await ragApi.schoolConfig(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rag/school-config',
      params: { schoolId: 1 },
    })
  })

  it('uploadDocument 应发起 POST', async () => {
    await ragApi.uploadDocument('ds001', 'doc.txt', '内容')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rag/document/upload',
      method: 'POST',
      params: { datasetId: 'ds001', documentName: 'doc.txt' },
      data: '内容',
    })
  })
})
