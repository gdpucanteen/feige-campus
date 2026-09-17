/**
 * 小程序 Inform API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { informApi } from './inform'

describe('Inform API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('submit 应发起 POST', async () => {
    const data = { contentId: 'c001', reason: '违规' }
    await informApi.submit(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/inform/submit',
      method: 'POST',
      data,
    })
  })

  it('page 应携带 params', async () => {
    await informApi.page({ page: 1, pageSize: 10, schoolId: 1, state: 0 })
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/inform/page')
  })

  it('handle 应发起 POST', async () => {
    await informApi.handle('i001', 1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/inform/i001/handle',
      method: 'POST',
      params: { state: 1 },
    })
  })
})
