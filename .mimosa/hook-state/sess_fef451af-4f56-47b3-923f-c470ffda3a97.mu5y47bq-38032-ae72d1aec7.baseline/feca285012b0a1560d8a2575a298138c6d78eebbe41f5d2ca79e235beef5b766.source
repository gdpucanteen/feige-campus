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

  it('P1-7: courseUpdate 应发起 PUT /v1/operation/course/{id}', async () => {
    const data = { courseName: '课程(改)', schoolId: 1 }
    await operationApi.courseUpdate('co001', data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/operation/course/co001',
      method: 'PUT',
      data,
    })
  })





})
