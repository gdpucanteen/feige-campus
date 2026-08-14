/**
 * 小程序 Score API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { scoreApi } from './score'

describe('Score API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('records 应携带 params', async () => {
    await scoreApi.records({ page: 1, pageSize: 10 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/score/records',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('balance 应发起 GET', async () => {
    await scoreApi.balance()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/score/balance' })
  })
})
