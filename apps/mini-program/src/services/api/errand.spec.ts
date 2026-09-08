/**
 * 小程序 Errand API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { errandApi } from './errand'

describe('Errand API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('publish 应发起 POST', async () => {
    const data = { title: '跑腿' }
    await errandApi.publish(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/publish',
      method: 'POST',
      data,
    })
  })

  it('publish 应透传后端订单实体（支付闭环需要 id/orderCost）', async () => {
    const order = { id: 'e123', orderTitle: '取快递', orderCost: 3.5, orderState: 0 }
    requestMock.mockResolvedValueOnce(order)
    const res = await errandApi.publish({ orderTitle: '取快递', orderCost: '3.5' })
    expect(res).toEqual(order)
  })

  it('list 应携带 params', async () => {
    await errandApi.list({ page: 1, pageSize: 10, schoolId: 1 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/list',
      params: { page: 1, pageSize: 10, schoolId: 1 },
    })
  })

  it('detail 应拼装 id 路径', async () => {
    await errandApi.detail('e001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/errand/e001' })
  })

  it('accept 应发起 POST', async () => {
    await errandApi.accept('e001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/e001/accept',
      method: 'POST',
    })
  })

  it('finish 应发起 POST', async () => {
    await errandApi.finish('e001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/e001/finish',
      method: 'POST',
    })
  })

  it('cancel 应发起 POST', async () => {
    await errandApi.cancel('e001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/e001/cancel',
      method: 'POST',
    })
  })

  it('myOrders 应携带 params', async () => {
    await errandApi.myOrders({ page: 1, pageSize: 10 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/my',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('appeal 应发起 POST 并携带 reason', async () => {
    await errandApi.appeal('e001', '原因')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/errand/e001/appeal',
      method: 'POST',
      params: { reason: '原因' },
    })
  })
})
