/**
 * UserLevel API + SensitiveWord API 测试补充
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { userLevelApi } from './userLevel'
import { sensitiveWordApi } from './sensitiveWord'

describe('UserLevel API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getMyLevelInfo 应发起 GET 请求', async () => {
    await userLevelApi.getMyLevelInfo()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user-level/info' })
  })



  it('getMyBadges 应获取我的徽章', async () => {
    await userLevelApi.getMyBadges()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user-level/badges' })
  })


})

describe('SensitiveWord API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getEnabledWords 应发起 GET 请求且不跳过缓存', async () => {
    await sensitiveWordApi.getEnabledWords()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/sensitive-words/list', skipCache: false })
  })
})
