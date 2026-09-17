/**
 * 小程序 Operation API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { operationApi } from './operation'

describe('Operation API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('signupCreate 应发起 POST', async () => {
    const data = { activityName: '活动' }
    await operationApi.signupCreate(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/signup/create',
      method: 'POST',
      data,
    })
  })

  it('signupList 应携带 params', async () => {
    await operationApi.signupList({ schoolId: 1, kind: 1 })
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/operation/signup/list')
  })

  it('signupDetail 应拼装路径', async () => {
    await operationApi.signupDetail('a001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/operation/signup/a001' })
  })

  it('courseList 应携带 schoolId', async () => {
    await operationApi.courseList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/course/list',
      params: { schoolId: 1 },
    })
  })

  it('courseAdd 应发起 POST', async () => {
    const data = { courseName: '课程', schoolId: 1 }
    await operationApi.courseAdd(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/course/add',
      method: 'POST',
      data,
    })
  })

  it('courseDelete 应发起 DELETE', async () => {
    await operationApi.courseDelete('co001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/course/co001',
      method: 'DELETE',
    })
  })

  it('advList 默认不传 showPosition', async () => {
    await operationApi.advList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/adv/list',
      params: { schoolId: 1, showPosition: undefined },
    })
  })

  it('advList 传 showPosition', async () => {
    await operationApi.advList(1, 'home')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/adv/list',
      params: { schoolId: 1, showPosition: 'home' },
    })
  })

  it('recordList 默认分页', async () => {
    await operationApi.recordList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/record/list',
      params: { schoolId: 1, pageNum: 1, pageSize: 10 },
    })
  })

  it('infocardList 默认不传 kind', async () => {
    await operationApi.infocardList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/infocard/list',
      params: { schoolId: 1, kind: undefined },
    })
  })

  it('subscriptionCount 应携带 templateId', async () => {
    await operationApi.subscriptionCount('tpl001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/subscription/count',
      params: { templateId: 'tpl001' },
    })
  })
})
