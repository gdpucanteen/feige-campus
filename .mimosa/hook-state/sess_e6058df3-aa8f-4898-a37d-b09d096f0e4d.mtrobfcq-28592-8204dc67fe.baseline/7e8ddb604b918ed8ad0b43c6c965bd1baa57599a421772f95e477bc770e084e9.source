/**
 * Content API 补充测试
 * 覆盖: getTopContents, checkModerator, moderateDelete, moderateToggleTop, moderateToggleSpecial,
 *       moderateFold, forward, markSolved, getSolvedContents, getTopicDetail, getTopicByName,
 *       toggleSubscribeTopic, isTopicSubscribed, getHotTopicsV2, getOfficialTopics, getMySubscribedTopics
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { contentApi } from './content'

describe('Content API 补充测试', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getTopContents 有 plateId 应携带参数', async () => {
    await contentApi.getTopContents('p001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/top',
      params: { plateId: 'p001' },
      skipCache: true,
    })
  })

  it('getTopContents 无 plateId params 应为 undefined', async () => {
    await contentApi.getTopContents()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/top',
      params: undefined,
      skipCache: true,
    })
  })

  it('checkModerator 应检查版主权限', async () => {
    await contentApi.checkModerator('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/moderator-check',
    })
  })

  it('moderateDelete 应发起 DELETE', async () => {
    await contentApi.moderateDelete('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/moderate-delete',
      method: 'DELETE',
    })
  })

  it('moderateToggleTop 应发起 PUT', async () => {
    await contentApi.moderateToggleTop('c001', true)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/moderate-top',
      method: 'PUT',
      params: { isTop: true },
    })
  })

  it('moderateToggleSpecial 应发起 PUT', async () => {
    await contentApi.moderateToggleSpecial('c001', false)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/moderate-special',
      method: 'PUT',
      params: { isSpecial: false },
    })
  })

  it('moderateFold 有 reason 应携带参数', async () => {
    await contentApi.moderateFold('c001', '违规内容')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/moderate-fold',
      method: 'PUT',
      params: { reason: '违规内容' },
    })
  })

  it('moderateFold 无 reason params 应为 undefined', async () => {
    await contentApi.moderateFold('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/moderate-fold',
      method: 'PUT',
      params: undefined,
    })
  })

  it('forward 有 comment 应携带参数', async () => {
    await contentApi.forward('c001', '转发理由')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/forward',
      method: 'POST',
      params: { comment: '转发理由' },
    })
  })

  it('forward 无 comment params 应为 undefined', async () => {
    await contentApi.forward('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/forward',
      method: 'POST',
      params: undefined,
    })
  })

  it('markSolved 默认 solved 为 true', async () => {
    await contentApi.markSolved('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/solved',
      method: 'PUT',
      params: { solved: true },
    })
  })

  it('markSolved 传 false 应取消解决', async () => {
    await contentApi.markSolved('c001', false)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/c001/solved',
      method: 'PUT',
      params: { solved: false },
    })
  })

  it('getSolvedContents 应携带参数', async () => {
    await contentApi.getSolvedContents({ page: 1, plateId: 'p001' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/solved',
      params: { page: 1, plateId: 'p001' },
    })
  })

  it('getTopicDetail 应获取话题详情', async () => {
    await contentApi.getTopicDetail('t001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/t001',
    })
  })

  it('getTopicByName 应按名称查询', async () => {
    await contentApi.getTopicByName('校园生活')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/by-name',
      params: { name: '校园生活' },
    })
  })

  it('toggleSubscribeTopic 应发起 POST', async () => {
    await contentApi.toggleSubscribeTopic('t001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/t001/subscribe',
      method: 'POST',
    })
  })

  it('isTopicSubscribed 应检查订阅状态', async () => {
    await contentApi.isTopicSubscribed('t001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/t001/subscribed',
    })
  })

  it('getHotTopicsV2 应获取热门话题', async () => {
    await contentApi.getHotTopicsV2(20)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/hot',
      params: { limit: 20 },
    })
  })

  it('getHotTopicsV2 默认 limit 为 10', async () => {
    await contentApi.getHotTopicsV2()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/hot',
      params: { limit: 10 },
    })
  })

  it('getOfficialTopics 应获取官方话题', async () => {
    await contentApi.getOfficialTopics()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/official',
    })
  })

  it('getMySubscribedTopics 应获取我的订阅', async () => {
    await contentApi.getMySubscribedTopics()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/content/topics/my-subscriptions',
    })
  })
})
