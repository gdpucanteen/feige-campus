/**
 * 小程序 PageBuilder API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { pageBuilderApi } from './pageBuilder'

describe('PageBuilder API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('getPublished 应拼装 pageKey 路径', async () => {
    await pageBuilderApi.getPublished('home')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/page-builder/published/home' })
  })
})
