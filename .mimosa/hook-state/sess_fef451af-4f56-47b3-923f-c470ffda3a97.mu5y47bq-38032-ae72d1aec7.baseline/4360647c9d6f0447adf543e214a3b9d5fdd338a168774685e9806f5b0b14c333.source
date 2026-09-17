/**
 * 小程序 Common API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { commonApi } from './common'

describe('Common API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })



  it('hotContents 应携带 schoolId 和 limit', async () => {
    await commonApi.hotContents(1, 10)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/common/hot',
      params: { schoolId: 1, limit: 10 },
    })
  })


  it('getConfig 应携带 schoolId 和 configType', async () => {
    await commonApi.getConfig(1, 'bbs')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/common/config',
      params: { schoolId: 1, configType: 'bbs' },
    })
  })

  it('detail 应拼装 contentId 路径', async () => {
    await commonApi.detail(123)
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/content/123', params: undefined })
  })

  it('detail 携带 userId', async () => {
    await commonApi.detail(123, 'u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/123',
      params: { userId: 'u001' },
    })
  })

  it('unreadCount returns the unified unread breakdown', async () => {
    await commonApi.unreadCount()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/common/unread-count' })
  })

})
