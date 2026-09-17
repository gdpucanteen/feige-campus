import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { socialApi } from './social'

describe('Social API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('submits a seven-day signup with the selected batch and profile', async () => {
    await socialApi.sevenDaySignup({ batchNum: '202609', sex: 'female', education: 'undergraduate' })

    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/social/seven-day/signup',
      method: 'POST',
      params: { batchNum: '202609', sex: 'female', education: 'undergraduate' },
    })
  })

  it('loads the current user seven-day information for a batch', async () => {
    await socialApi.sevenDayInfo('202609')

    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/social/seven-day/info',
      params: { batchNum: '202609' },
    })
  })

  it('quits the seven-day square for a batch', async () => {
    await socialApi.sevenDayQuit('202609')

    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/social/seven-day/quit',
      method: 'POST',
      params: { batchNum: '202609' },
    })
  })

  it('likes or unlikes a target in the seven-day square', async () => {
    await socialApi.sevenDayLike({ batchNum: '202609', targetUserId: 'u-2', likeState: 1 })

    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/social/seven-day/like',
      method: 'POST',
      params: { batchNum: '202609', targetUserId: 'u-2', likeState: 1 },
    })
  })

  it('checks mutual like state for a target', async () => {
    await socialApi.sevenDayJudgeLike({ batchNum: '202609', targetUserId: 'u-2' })

    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/social/seven-day/judge-like',
      method: 'POST',
      params: { batchNum: '202609', targetUserId: 'u-2' },
    })
  })

  it('loads both seven-day like lists', async () => {
    await socialApi.sevenDayMyLikes('202609')
    await socialApi.sevenDayWhoLikesMe('202609')

    expect(requestMock).toHaveBeenNthCalledWith(1, {
      url: '/v1/social/seven-day/my-likes',
      params: { batchNum: '202609' },
    })
    expect(requestMock).toHaveBeenNthCalledWith(2, {
      url: '/v1/social/seven-day/who-likes-me',
      params: { batchNum: '202609' },
    })
  })
})
