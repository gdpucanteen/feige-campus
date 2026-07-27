/**
 * 小程序 Content API 单元测试
 * 覆盖: getHome/getDetail/publish/like/collect/checkLike/checkCollect/delete/comments/comment/likeComment
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { contentApi } from './content'

describe('Content API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  // ============ getHome ============
  it('getHome 应携带 params 发起 GET 请求', async () => {
    const params = { page: 1, pageSize: 20, schoolId: 1 }
    await contentApi.getHome(params)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/home',
      params,
    })
  })

  // ============ getDetail ============
  it('getDetail 应拼装 contentId 路径', async () => {
    await contentApi.getDetail('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001',
      params: undefined,
    })
  })

  it('getDetail 传 userId 时应携带 params', async () => {
    await contentApi.getDetail('c001', 'u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001',
      params: { userId: 'u001' },
    })
  })

  // ============ publish ============
  it('publish 应发起 POST 请求', async () => {
    const data = { title: 'test', text: 'content', plateId: 1 }
    await contentApi.publish(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/publish',
      method: 'POST',
      data,
    })
  })

  // ============ like ============
  it('like 应发起 POST 请求', async () => {
    await contentApi.like('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/like',
      method: 'POST',
    })
  })

  // ============ collect ============
  it('collect 应发起 POST 请求 (Bug#56)', async () => {
    await contentApi.collect('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/collect',
      method: 'POST',
    })
  })

  // ============ checkLike ============
  it('checkLike 应携带 targetId 和 isContent 参数 (Bug#57)', async () => {
    await contentApi.checkLike('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/check',
      params: { targetId: 'c001', isContent: 1 },
    })
  })

  // ============ checkCollect ============
  it('checkCollect 应使用专用端点 (B2修复)', async () => {
    await contentApi.checkCollect('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/check-collect',
    })
  })

  // ============ delete ============
  it('delete 应发起 DELETE 请求', async () => {
    await contentApi.delete('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001',
      method: 'DELETE',
    })
  })

  // ============ comments ============
  it('comments 应拼装 contentId 路径', async () => {
    const params = { page: 1, pageSize: 10 }
    await contentApi.comments('c001', params)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/main/c001',
      params,
    })
  })

  // ============ comment ============
  it('comment 应发起 POST 并自动注入 contentId', async () => {
    const data = { text: '评论内容' }
    await contentApi.comment('c001', data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/publish',
      method: 'POST',
      data: { ...data, contentId: 'c001' },
    })
  })

  // ============ likeComment ============
  it('likeComment 应发起 POST 并携带 isLike 参数', async () => {
    await contentApi.likeComment('cm001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/cm001/like',
      method: 'POST',
      params: { isLike: true },
    })
  })

  // ============ getPlates ============
  it('getPlates 默认 cateId 为 0', async () => {
    await contentApi.getPlates(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/plates',
      params: { schoolId: 1, cateId: 0 },
    })
  })

  it('getPlates 传 cateId 时应携带', async () => {
    await contentApi.getPlates(1, 3)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/plates',
      params: { schoolId: 1, cateId: 3 },
    })
  })

  // ============ toggleJoinPlate ============
  it('toggleJoinPlate 应发起 POST 请求', async () => {
    await contentApi.toggleJoinPlate('p001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/plates/p001/join',
      method: 'POST',
    })
  })

  // ============ detail (别名) ============
  it('detail 别名应与 getDetail 行为一致', async () => {
    await contentApi.detail('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001',
      params: undefined,
    })
  })
})
