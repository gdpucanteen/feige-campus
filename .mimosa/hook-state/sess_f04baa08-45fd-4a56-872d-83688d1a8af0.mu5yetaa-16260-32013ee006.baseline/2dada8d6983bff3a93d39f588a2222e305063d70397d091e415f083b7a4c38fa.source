/**
 * 小程序 Chat API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { chatApi } from './chat'

describe('Chat API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('send 应发起 POST 并携带 data', async () => {
    const data = { content: 'hello', chaterId: 'c001' }
    await chatApi.send(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/chat/send',
      method: 'POST',
      data,
    })
  })

  it('messages 应携带 params', async () => {
    await chatApi.messages({ chaterId: 'c001', page: 1, pageSize: 20 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/chat/messages',
      params: { chaterId: 'c001', page: 1, pageSize: 20 },
    })
  })

  it('markRead 应发起 POST', async () => {
    await chatApi.markRead('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/chat/read',
      method: 'POST',
      params: { chaterId: 'c001' },
    })
  })

  it('list 应发起 GET', async () => {
    await chatApi.list()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/chat/list' })
  })

  it('delete 应发起 DELETE', async () => {
    await chatApi.delete('c001')
    expect(requestMock.mock.calls[0][0].method).toBe('DELETE')
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/chat/delete')
  })

  it('delete 携带可选参数', async () => {
    await chatApi.delete('c001', 'group', 'o001')
    expect(requestMock.mock.calls[0][0].params).toEqual({
      chaterId: 'c001',
      chatType: 'group',
      orderId: 'o001',
    })
  })

  it('recallMessage 应发起 POST', async () => {
    await chatApi.recallMessage('m001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/chat/recall',
      method: 'POST',
      params: { messageId: 'm001' },
    })
  })
})
