/**
 * 小程序 Reward API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { rewardApi } from './reward'

describe('Reward API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('create 应发起 POST', async () => {
    const data = { contentId: 'c001', rewardTitle: '悬赏', rewardContent: '描述', rewardScore: 10 }
    await rewardApi.create(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/reward/create',
      method: 'POST',
      data,
    })
  })

  it('getByContent 应拼装路径', async () => {
    await rewardApi.getByContent('c001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/reward/content/c001' })
  })

  it('claim 应发起 POST 并携带 answerId', async () => {
    await rewardApi.claim('r001', 'a001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/reward/r001/claim',
      method: 'POST',
      params: { answerId: 'a001' },
    })
  })

  it('finish 应发起 POST', async () => {
    await rewardApi.finish('r001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/reward/r001/finish',
      method: 'POST',
    })
  })
})
