/**
 * 小程序 Comment API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { commentApi } from './comment'

describe('Comment API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('publish 应发起 POST', async () => {
    const data = { contentId: 'c001', content: '评论' }
    await commentApi.publish(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/publish',
      method: 'POST',
      data,
    })
  })

  it('getMain 默认分页', async () => {
    await commentApi.getMain('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/main/c001',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('getMain 自定义分页', async () => {
    await commentApi.getMain('c001', 3, 50)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/main/c001',
      params: { page: 3, pageSize: 50 },
    })
  })

  it('getChild 应拼装路径', async () => {
    await commentApi.getChild('cm001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/comment/child/cm001' })
  })

  it('like 默认 isLike=true', async () => {
    await commentApi.like('cm001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/cm001/like',
      method: 'POST',
      params: { isLike: true },
    })
  })

  it('like isLike=false', async () => {
    await commentApi.like('cm001', false)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/cm001/like',
      method: 'POST',
      params: { isLike: false },
    })
  })

  it('delete 应发起 DELETE', async () => {
    await commentApi.delete('cm001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/cm001',
      method: 'DELETE',
    })
  })
})
