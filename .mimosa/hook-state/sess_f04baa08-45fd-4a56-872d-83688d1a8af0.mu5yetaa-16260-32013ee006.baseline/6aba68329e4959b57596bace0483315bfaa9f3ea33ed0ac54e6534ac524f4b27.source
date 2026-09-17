/**
 * 小程序 Admire API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { admireApi } from './admire'

describe('Admire API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('like 默认 isContent=1', async () => {
    await admireApi.like('t001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/like',
      method: 'POST',
      params: { targetId: 't001', isContent: 1 },
    })
  })

  it('like 自定义 isContent=0', async () => {
    await admireApi.like('t001', 0)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/like',
      method: 'POST',
      params: { targetId: 't001', isContent: 0 },
    })
  })

  it('dislike 默认 isContent=1', async () => {
    await admireApi.dislike('t001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/dislike',
      method: 'POST',
      params: { targetId: 't001', isContent: 1 },
    })
  })

  it('check 应发起 GET', async () => {
    await admireApi.check('t001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/check',
      params: { targetId: 't001', isContent: 1 },
    })
  })

  it('check 自定义 isContent', async () => {
    await admireApi.check('t001', 0)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/check',
      params: { targetId: 't001', isContent: 0 },
    })
  })
})
