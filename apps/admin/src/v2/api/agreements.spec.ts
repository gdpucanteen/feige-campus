/**
 * 协议 API 模块（V109）单测——mock apiClient 钉三件事：
 * 路径表逐字对齐契约（list/detail/publish/offline）、幂等键随写操作携带、
 * GET 不带 body / POST 带 JSON body 的动词选型。材料本体只进不出。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiClient = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))
const generateIdempotencyKey = vi.hoisted(() => vi.fn(() => 'idem-fixed'))
vi.mock('./client', () => ({ apiClient, generateIdempotencyKey }))

import {
  AGREEMENT_PATHS,
  getAgreement,
  listAgreements,
  offlineAgreement,
  publishAgreement,
  updateAgreement,
} from './agreements'

describe('协议 API 模块（V109）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('路径表逐字对齐契约（V109 /admin/agreements 族）', () => {
    expect(AGREEMENT_PATHS.list).toBe('/api/v2/admin/agreements')
    expect(AGREEMENT_PATHS.detail('USER_AGREEMENT')).toBe('/api/v2/admin/agreements/USER_AGREEMENT')
    expect(AGREEMENT_PATHS.publish('PRIVACY_POLICY')).toBe('/api/v2/admin/agreements/PRIVACY_POLICY/publish')
    expect(AGREEMENT_PATHS.offline('RIDER_AGREEMENT')).toBe('/api/v2/admin/agreements/RIDER_AGREEMENT/offline')
  })

  it('list/detail 走 GET 且不带 body；写操作走对应动词且携带幂等键', async () => {
    apiClient.get.mockResolvedValue({ items: [] })
    apiClient.put.mockResolvedValue({ docKey: 'USER_AGREEMENT' })
    apiClient.post.mockResolvedValue({ docKey: 'USER_AGREEMENT', status: 'PUBLISHED' })

    await listAgreements({ skipCache: true })
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/admin/agreements', undefined,
      { skipCache: true })

    await getAgreement('USER_AGREEMENT')
    expect(apiClient.get).toHaveBeenLastCalledWith('/api/v2/admin/agreements/USER_AGREEMENT',
      undefined, undefined)

    await updateAgreement('USER_AGREEMENT', { title: 'T', content: 'C', version: 'v2', reason: '更新' })
    expect(apiClient.put).toHaveBeenCalledWith('/api/v2/admin/agreements/USER_AGREEMENT',
      { title: 'T', content: 'C', version: 'v2', reason: '更新' },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })

    await publishAgreement('USER_AGREEMENT', { reason: '发布' })
    expect(apiClient.post).toHaveBeenCalledWith('/api/v2/admin/agreements/USER_AGREEMENT/publish',
      { reason: '发布' },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })

    await offlineAgreement('USER_AGREEMENT', { reason: '下线' })
    expect(apiClient.post).toHaveBeenLastCalledWith('/api/v2/admin/agreements/USER_AGREEMENT/offline',
      { reason: '下线' },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })
  })
})
