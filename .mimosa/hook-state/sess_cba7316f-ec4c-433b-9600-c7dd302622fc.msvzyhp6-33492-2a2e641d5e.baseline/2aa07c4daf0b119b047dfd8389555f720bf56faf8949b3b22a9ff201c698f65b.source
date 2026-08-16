/**
 * 小程序 Remind API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { remindApi } from './remind'

describe('Remind API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('page 默认分页', async () => {
    await remindApi.page()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/remind/page',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('page 自定义分页', async () => {
    await remindApi.page(3, 50)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/remind/page',
      params: { page: 3, pageSize: 50 },
    })
  })

  it('pageByType 应携带 type', async () => {
    await remindApi.pageByType(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/remind/type',
      params: { type: 1, page: 1, pageSize: 10 },
    })
  })

  it('markRead 应发起 POST', async () => {
    await remindApi.markRead('r001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/remind/read',
      method: 'POST',
      params: { remindId: 'r001' },
    })
  })

  it('markAllRead 应发起 POST', async () => {
    await remindApi.markAllRead()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/remind/read-all',
      method: 'POST',
    })
  })

  it('unread 应发起 GET', async () => {
    await remindApi.unread()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/remind/unread' })
  })

  it('delete 应发起 DELETE', async () => {
    await remindApi.delete('r001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/remind/r001',
      method: 'DELETE',
    })
  })
})
