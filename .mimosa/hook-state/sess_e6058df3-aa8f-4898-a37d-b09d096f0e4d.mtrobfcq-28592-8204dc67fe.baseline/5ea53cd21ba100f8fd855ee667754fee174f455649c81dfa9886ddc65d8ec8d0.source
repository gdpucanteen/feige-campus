/**
 * 小程序 Activity API 单元测试
 * 覆盖: list/detail/signUp/cancelSignUp/checkIn/hasSignedUp/myActivities
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { activityApi } from './activity'

describe('Activity API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('list 应携带 params', async () => {
    await activityApi.list({ page: 1, pageSize: 10, schoolId: 1 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/list',
      params: { page: 1, pageSize: 10, schoolId: 1 },
    })
  })

  it('owner and activity management endpoints use the documented routes', async () => {
    const owner = { ownerName: '学生会', ownerType: 2 }
    await activityApi.applyOwner(owner)
    await activityApi.getMyOwnerInfo()
    await activityApi.getOwnerList({ schoolId: 1, state: 1 })
    await activityApi.createActivity({
      title: '迎新', kind: 1, alumniOnly: 0, deposit: 0, quota: 100, deadline: '2026-09-10',
    })

    expect(requestMock.mock.calls.map(([config]) => config)).toEqual([
      { url: '/v1/activity/owner/apply', method: 'POST', data: owner },
      { url: '/v1/activity/owner/me' },
      { url: '/v1/activity/owner/list', params: { schoolId: 1, state: 1 } },
      {
        url: '/v1/activity',
        method: 'POST',
        data: { title: '迎新', kind: 1, alumniOnly: 0, deposit: 0, quota: 100, deadline: '2026-09-10' },
      },
    ])
  })

  it('detail 应拼装 activityId 路径', async () => {
    await activityApi.detail('a001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/activity/a001' })
  })

  it('signUp 应发起 POST 并携带 data', async () => {
    await activityApi.signUp('a001', { name: '张三', phone: '13800000000', remark: '备注' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/sign-up',
      method: 'POST',
      data: { name: '张三', phone: '13800000000', remark: '备注' },
    })
  })

  it('cancelSignUp 应发起 DELETE', async () => {
    await activityApi.cancelSignUp('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/sign-up',
      method: 'DELETE',
    })
  })

  it('checkIn 应发起 POST', async () => {
    await activityApi.checkIn('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/check-in',
      method: 'POST',
    })
  })

  it('hasSignedUp 应发起 GET', async () => {
    await activityApi.hasSignedUp('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/signed-up',
    })
  })

  it('myActivities 默认分页参数', async () => {
    await activityApi.myActivities()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/my',
      params: { page: 1, pageSize: 20 },
    })
  })

  it('myActivities 自定义分页参数', async () => {
    await activityApi.myActivities(3, 50)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/my',
      params: { page: 3, pageSize: 50 },
    })
  })

  it('getParticipants uses default and custom pagination', async () => {
    await activityApi.getParticipants('a001')
    await activityApi.getParticipants('a002', 3, 50)
    expect(requestMock.mock.calls).toEqual([
      [{ url: '/v1/activity/a001/participants', params: { page: 1, pageSize: 20 } }],
      [{ url: '/v1/activity/a002/participants', params: { page: 3, pageSize: 50 } }],
    ])
  })
})
