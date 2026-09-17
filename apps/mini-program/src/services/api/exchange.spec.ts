/**
 * 小程序 Exchange API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { exchangeApi } from './exchange'

describe('Exchange API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('items 默认分页', async () => {
    await exchangeApi.items()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/exchange/items',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('items 自定义分页', async () => {
    await exchangeApi.items(3, 50)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/exchange/items',
      params: { page: 3, pageSize: 50 },
    })
  })

  it('redeem 应发起 POST', async () => {
    await exchangeApi.redeem(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/exchange/1/redeem',
      method: 'POST',
    })
  })

  it('records 默认分页', async () => {
    await exchangeApi.records()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/exchange/records',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('records 自定义分页', async () => {
    await exchangeApi.records(2, 20)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/exchange/records',
      params: { page: 2, pageSize: 20 },
    })
  })
})
