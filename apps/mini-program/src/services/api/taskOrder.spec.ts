/**
 * 小程序 TaskOrder API 单元测试
 * 覆盖任务订单的创建、查询、申请、完成、取消
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { taskOrderApi } from './taskOrder'

describe('TaskOrder API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('create 应发起 POST 请求并携带 data', async () => {
    const data = { orderTitle: '帮我取快递', orderContent: '描述', orderCost: 5 }
    await taskOrderApi.create(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/task-order/create',
      method: 'POST',
      data,
    })
  })

  it('list 应携带分页参数', async () => {
    await taskOrderApi.list({ page: 1, pageSize: 20 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/task-order/list',
      params: { page: 1, pageSize: 20 },
    })
  })

  it('detail 应拼装 orderId 路径参数', async () => {
    await taskOrderApi.detail('to001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/task-order/to001',
    })
  })

  it('apply 应发起 POST 申请接单', async () => {
    await taskOrderApi.apply('to001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/task-order/to001/apply',
      method: 'POST',
    })
  })

  it('finish 应发起 POST 完成任务', async () => {
    await taskOrderApi.finish('to001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/task-order/to001/finish',
      method: 'POST',
    })
  })

  it('cancel 应发起 POST 取消任务', async () => {
    await taskOrderApi.cancel('to001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/task-order/to001/cancel',
      method: 'POST',
    })
  })
})
