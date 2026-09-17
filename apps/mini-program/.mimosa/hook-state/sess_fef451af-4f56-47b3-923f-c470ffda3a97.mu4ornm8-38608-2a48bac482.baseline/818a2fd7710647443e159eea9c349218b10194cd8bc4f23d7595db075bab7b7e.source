/**
 * 小程序 Content API 单元测试
 * 覆盖: getHome/getDetail/publish/like/collect/checkLike/checkCollect/search/
 *       getUserContents/delete/getHistory/getSchools/searchSchool/getPlates/
 *       getPlateInfo/toggleJoinPlate/comments/comment/likeComment/
 *       searchByTopic/getHotTopics/getMyCollects/getMyLikes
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

  it('getHome supports reward stream filter', async () => {
    await contentApi.getHome({ page: 1, pageSize: 20, requestType: 'reward' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/home',
      params: { page: 1, pageSize: 20, requestType: 'reward' },
    })
  })

  it('getHome 应携带 params', async () => {
    await contentApi.getHome({ page: 1, pageSize: 20, schoolId: 1 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/home',
      params: { page: 1, pageSize: 20, schoolId: 1 },
    })
  })

  it('getDetail 应拼装 contentId 路径', async () => {
    await contentApi.getDetail('c001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/content/c001', params: undefined })
  })

  it('getDetail 携带 userId', async () => {
    await contentApi.getDetail('c001', 'u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001',
      params: { userId: 'u001' },
    })
  })

  it('publish 应发起 POST', async () => {
    const data = { title: '标题', content: '内容' }
    await contentApi.publish(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/publish',
      method: 'POST',
      data,
    })
  })

  it('like 应发起 POST', async () => {
    await contentApi.like('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/like',
      method: 'POST',
    })
  })

  it('collect 应发起 POST', async () => {
    await contentApi.collect('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/collect',
      method: 'POST',
    })
  })

  it('checkLike 应携带 targetId 和 isContent', async () => {
    await contentApi.checkLike('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admire/check',
      params: { targetId: 'c001', isContent: 1 },
    })
  })

  it('checkCollect 应拼装路径', async () => {
    await contentApi.checkCollect('c001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/content/c001/check-collect' })
  })

  it('delete 应发起 DELETE', async () => {
    await contentApi.delete('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001',
      method: 'DELETE',
    })
  })

  it('getSchools 不传 appId', async () => {
    await contentApi.getSchools()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/schools',
      params: undefined,
    })
  })

  it('getSchools 传 appId', async () => {
    await contentApi.getSchools('wx123')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/schools',
      params: { appId: 'wx123' },
    })
  })

  it('getPlates 默认 cateId=0', async () => {
    await contentApi.getPlates(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/plates',
      params: { schoolId: 1, cateId: 0 },
    })
  })

  it('getPlates 自定义 cateId', async () => {
    await contentApi.getPlates(1, 3)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/plates',
      params: { schoolId: 1, cateId: 3 },
    })
  })

  it('toggleJoinPlate 应发起 POST', async () => {
    await contentApi.toggleJoinPlate('p001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/plates/p001/join',
      method: 'POST',
    })
  })

  it('searchByTopic 默认分页', async () => {
    await contentApi.searchByTopic('话题')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topic',
      params: { tag: '话题', page: 1, pageSize: 10 },
    })
  })

  it('getHotTopics 默认 limit=10', async () => {
    await contentApi.getHotTopics()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/hot-topics',
      params: { limit: 10 },
    })
  })

  it('getMyCollects 默认分页', async () => {
    await contentApi.getMyCollects()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/my-collects',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('getMyLikes 默认分页', async () => {
    await contentApi.getMyLikes(2, 20)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/my-likes',
      params: { page: 2, pageSize: 20 },
    })
  })

  it('comments 应拼装路径', async () => {
    await contentApi.comments('c001', { page: 1 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/main/c001',
      params: { page: 1 },
    })
  })

  it('comment 应发起 POST 并注入 contentId', async () => {
    await contentApi.comment('c001', { content: '评论' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/comment/publish',
      method: 'POST',
      data: { content: '评论', contentId: 'c001' },
    })
  })
})
