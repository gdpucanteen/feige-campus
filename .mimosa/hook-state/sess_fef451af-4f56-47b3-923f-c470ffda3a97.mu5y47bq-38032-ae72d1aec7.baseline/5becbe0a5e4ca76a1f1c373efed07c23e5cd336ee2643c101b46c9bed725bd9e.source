/**
 * 小程序 ClockIn API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { clockInApi, normalizeClockInRecords } from './clockIn'

describe('ClockIn API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('activityList 应携带 schoolId', async () => {
    await clockInApi.activityList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/clock-in/activity/list',
      params: { schoolId: 1 },
    })
  })

  it('activityDetail 应拼装路径', async () => {
    await clockInApi.activityDetail('a001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/clock-in/activity/a001' })
  })

  it('pay 应发起 POST', async () => {
    await clockInApi.pay('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/clock-in/pay',
      method: 'POST',
      params: { activityId: 'a001' },
    })
  })

  it('checkToday 应携带 activityId', async () => {
    await clockInApi.checkToday('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/clock-in/check-today',
      params: { activityId: 'a001' },
    })
  })

  it('myRecords 应携带 activityId', async () => {
    await clockInApi.myRecords('a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/clock-in/my-records',
      params: { activityId: 'a001' },
    })
  })

  it('normalizeClockInRecords 支持数组和旧分页 envelope', () => {
    const record = { id: 'r1', clockDate: '2026-09-04' }
    expect(normalizeClockInRecords([record])).toEqual([record])
    expect(normalizeClockInRecords({ list: [record], total: 1 })).toEqual([record])
    expect(normalizeClockInRecords({ records: [record] })).toEqual([])
  })
})
