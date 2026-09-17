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

  it('checkIn 携带核销码时应随 body 提交 verifyCode', async () => {
    await activityApi.checkIn('a001', '123456')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/check-in',
      method: 'POST',
      data: { verifyCode: '123456' },
    })
  })

  it('mySignUp 应 GET 我的报名记录', async () => {
    await activityApi.mySignUp('a001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/activity/a001/my-signup' })
  })

  it('verify 应发起 POST 并携带 6 位核销码', async () => {
    await activityApi.verify('a001', '654321')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/verify',
      method: 'POST',
      data: { code: '654321' },
    })
  })

  it('hasSignedUp 应发起 GET', async () => {
    await activityApi.hasSignedUp('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/activity/a001/signed-up',
    })
  })



})
