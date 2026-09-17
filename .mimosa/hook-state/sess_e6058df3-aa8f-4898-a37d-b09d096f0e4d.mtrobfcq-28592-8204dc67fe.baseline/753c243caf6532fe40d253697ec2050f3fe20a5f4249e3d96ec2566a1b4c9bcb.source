/**
 * 小程序 Auxiliary API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { auxiliaryApi } from './auxiliary'

describe('Auxiliary API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('checkContent 应发起 POST', async () => {
    await auxiliaryApi.checkContent('c001', 1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auxiliary/check',
      method: 'POST',
      params: { contentId: 'c001', schoolId: 1 },
    })
  })

  it('toggleBlock 应发起 POST', async () => {
    await auxiliaryApi.toggleBlock('u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auxiliary/block/toggle',
      method: 'POST',
      params: { targetId: 'u001' },
    })
  })

  it('isBlocked 应发起 GET', async () => {
    await auxiliaryApi.isBlocked('u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auxiliary/block/check',
      params: { targetId: 'u001' },
    })
  })

  it('getVotes 应拼装 contentId 路径', async () => {
    await auxiliaryApi.getVotes('c001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/auxiliary/vote/c001' })
  })

  it('vote 应发起 POST', async () => {
    await auxiliaryApi.vote('v001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auxiliary/vote/v001',
      method: 'POST',
    })
  })

  it('createVote 默认参数', async () => {
    await auxiliaryApi.createVote('c001', 0, '选项1,选项2')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auxiliary/vote/create',
      method: 'POST',
      params: { contentId: 'c001', isMultiple: 0, optionText: '选项1,选项2', deadlineDays: 7 },
    })
  })

  it('createVote 自定义参数', async () => {
    await auxiliaryApi.createVote('c001', 1, 'A,B,C', 14)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/auxiliary/vote/create',
      method: 'POST',
      params: { contentId: 'c001', isMultiple: 1, optionText: 'A,B,C', deadlineDays: 14 },
    })
  })
})
