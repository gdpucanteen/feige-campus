/**
 * 小程序 Secondhand API 单元测试
 * 覆盖二手商品 CRUD + 二手聊天 API
 * T5.1/T5.2: createOrder 仅传 itemId，金额由服务端产出
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { secondhandApi, secondhandChatApi } from './secondhand'

describe('Secondhand API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  describe('secondhandApi', () => {
    it('list 应携带分页参数', async () => {
      await secondhandApi.list({ page: 1, size: 10 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand',
        params: { page: 1, size: 10 },
      })
    })

    it('detail 应拼装 id 路径参数', async () => {
      await secondhandApi.detail('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001',
      })
    })

    it('publish 应发起 POST 请求并携带 data', async () => {
      const data = { orderTitle: '二手书', orderContent: '描述', orderCost: 15 }
      await secondhandApi.publish(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand',
        method: 'POST',
        data,
      })
    })

    it('updateStatus 应发起 PUT 并以 status 为 params', async () => {
      await secondhandApi.updateStatus('sh001', 2)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/status',
        method: 'PUT',
        params: { status: 2 },
      })
    })

    it('my 应发起 GET 查询我的二手商品', async () => {
      await secondhandApi.my({ page: 1 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/my',
        params: { page: 1 },
      })
    })

    it('categories 应发起 GET 查询分类列表', async () => {
      await secondhandApi.categories()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/categories',
      })
    })

    it('createOrder (T5.1) 应仅传 itemId，不含金额', async () => {
      await secondhandApi.createOrder('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/order',
        method: 'POST',
        data: { itemId: 'sh001' },
      })
    })
  })

  describe('secondhandChatApi', () => {
    it('send 应发起 POST 发送聊天消息', async () => {
      const data = { receiverId: 'u002', messageContent: '你好' }
      await secondhandChatApi.send(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/send',
        method: 'POST',
        data,
      })
    })

    it('list 无 chaterId 时 params 应为 undefined', async () => {
      await secondhandChatApi.list()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/list',
        params: undefined,
        skipCache: true, // P0-3: 实时会话禁用 GET 缓存
      })
    })

    it('list 有 chaterId 时应携带参数', async () => {
      await secondhandChatApi.list('u002')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/list',
        params: { chaterId: 'u002' },
        skipCache: true, // P0-3: 实时会话禁用 GET 缓存
      })
    })

    it('markRead 应发起 PUT 标记已读', async () => {
      await secondhandChatApi.markRead('chat001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/read/chat001',
        method: 'PUT',
      })
    })

    it('unread 应发起 GET 查询未读数', async () => {
      await secondhandChatApi.unread()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/unread',
      })
    })
  })
})
