/**
 * 管理端新增接口封装单元测试（8 个新端点）
 * 覆盖: taskOrderApi.adminUpdateState / partyApi.adminClose / rewardApi.adminSettle /
 *       scoreApi.adminRecords / lotteryApi.adminInviteParticipants / secondhandApi.adminDelete /
 *       adminApi.getAITokenUsage / socialFeatureApi.adminSevenDayCouples
 * 对齐后端: AdminTaskOrderController / AdminPartyController / AdminRewardController(settle) /
 *       AdminScoreController / AdminInviteCodeController / AdminSecondhandController(delete) /
 *       AdminMonitorController(usage) / AdminSevenDayController
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
  setToken: vi.fn(),
  getToken: vi.fn(() => null),
  getCurrentSchoolId: vi.fn(() => 1),
  ApiError: class ApiError extends Error {
    constructor(public code: number, message: string) { super(message) }
  },
}))

import { taskOrderApi, partyApi, rewardApi, scoreApi, lotteryApi, secondhandApi, adminApi, socialFeatureApi } from './modules'

describe('管理端新增接口封装', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('taskOrderApi.adminUpdateState 应发起 PUT /v1/admin/task-order/{id}/state 并携带 state', async () => {
    await taskOrderApi.adminUpdateState('o1', 3)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/task-order/o1/state',
      method: 'PUT',
      params: { state: 3 },
    })
    await taskOrderApi.adminUpdateState('o2', 10)
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/v1/admin/task-order/o2/state',
      method: 'PUT',
      params: { state: 10 },
    })
  })

  it('partyApi.adminClose 应发起 PUT /v1/admin/party/{id}/close', async () => {
    await partyApi.adminClose('p1')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/party/p1/close',
      method: 'PUT',
    })
  })

  it('rewardApi.adminSettle 应发起 PUT /v1/admin/reward/{id}/settle', async () => {
    await rewardApi.adminSettle('r1')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/reward/r1/settle',
      method: 'PUT',
    })
  })

  it('scoreApi.adminRecords 应发起 GET /v1/admin/score/records 并携带过滤参数', async () => {
    await scoreApi.adminRecords({ page: 2, pageSize: 20, userId: 'u1', actionType: 6 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/score/records',
      params: { page: 2, pageSize: 20, userId: 'u1', actionType: 6 },
    })
  })

  it('scoreApi.adminRecords 可选参数为 undefined 时不下发', async () => {
    await scoreApi.adminRecords({ page: 1, pageSize: 10 })
    const call = requestMock.mock.calls[0][0]
    expect(call.url).toBe('/v1/admin/score/records')
    expect(call.params).toEqual({ page: 1, pageSize: 10, userId: undefined, actionType: undefined })
  })

  it('lotteryApi.adminInviteParticipants 应拼装 lotteryId 路径', async () => {
    await lotteryApi.adminInviteParticipants('lot1', { page: 1, pageSize: 10 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/invite-code/lot1/participants',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('secondhandApi.adminDelete 应发起 DELETE /v1/admin/secondhand/{id}', async () => {
    await secondhandApi.adminDelete('sh1')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/secondhand/sh1',
      method: 'DELETE',
    })
  })

  it('adminApi.getAITokenUsage 应发起 GET /v1/admin/ai-token/usage 并携带搜索参数', async () => {
    await adminApi.getAITokenUsage({ page: 1, pageSize: 20, keyword: '张三' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/ai-token/usage',
      params: { page: 1, pageSize: 20, keyword: '张三' },
    })
  })

  it('socialFeatureApi.adminSevenDayCouples 应发起 GET /v1/admin/seven-day/couples 并支持批次过滤', async () => {
    await socialFeatureApi.adminSevenDayCouples({ page: 3, pageSize: 50, batchNum: '20260101' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/admin/seven-day/couples',
      params: { page: 3, pageSize: 50, batchNum: '20260101' },
    })
  })
})
