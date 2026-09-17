/**
 * 小程序 Lottery API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { lotteryApi } from './lottery'

describe('Lottery API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('create 应发起 POST', async () => {
    const data = { contentId: 'c001', prizes: [{ prizeName: '一等奖', prizeCount: 1 }] }
    await lotteryApi.create(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/create',
      method: 'POST',
      data,
    })
  })

  it('participate 应发起 POST', async () => {
    await lotteryApi.participate('l001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/participate',
      method: 'POST',
      params: { lotteryId: 'l001' },
    })
  })

  it('draw 应发起 POST', async () => {
    await lotteryApi.draw('l001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/draw',
      method: 'POST',
      params: { lotteryId: 'l001' },
    })
  })

  it('cancel 应发起 POST', async () => {
    await lotteryApi.cancel('l001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/cancel',
      method: 'POST',
      params: { lotteryId: 'l001' },
    })
  })

  it('checkParticipated 应携带 lotteryId', async () => {
    await lotteryApi.checkParticipated('l001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/checkParticipated',
      params: { lotteryId: 'l001' },
    })
  })

  it('prizes 应携带 lotteryId', async () => {
    await lotteryApi.prizes('l001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/prizes',
      params: { lotteryId: 'l001' },
    })
  })

  it('detailByContent 应携带 contentId', async () => {
    await lotteryApi.detailByContent('c001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/lottery/detail/byContent',
      params: { contentId: 'c001' },
    })
  })
})
