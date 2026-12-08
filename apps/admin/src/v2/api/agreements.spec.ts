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
  createAgreement,
  cancelAgreementSchedule,
  getAgreement,
  getAgreementActionPolicy,
  getAgreementSchedule,
  getAgreementRevision,
  listAgreements,
  listAgreementRevisions,
  listPublishedAgreements,
  offlineAgreement,
  publishAgreement,
  scheduleAgreement,
  updateAgreement,
  updateAgreementActionPolicy,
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

  it('业务动作适用条款读写使用契约路径，写入携带幂等键', async () => {
    apiClient.get.mockResolvedValue({ actionKey: 'SECONDHAND_ORDER_CREATE', editRevision: 1, clauses: [] })
    apiClient.put.mockResolvedValue({ actionKey: 'SECONDHAND_ORDER_CREATE', editRevision: 2, clauses: [] })
    const path = '/api/v2/admin/agreements/actions/SECONDHAND_ORDER_CREATE'
    await getAgreementActionPolicy('SECONDHAND_ORDER_CREATE')
    expect(apiClient.get).toHaveBeenCalledWith(path, undefined, undefined)
    await updateAgreementActionPolicy('SECONDHAND_ORDER_CREATE', {
      editRevision: 1,
      clauses: [{ docKey: 'TRADING_RULES', explicitConsentRequired: true }],
      reason: '调整订单规则',
    })
    expect(apiClient.put).toHaveBeenCalledWith(path, {
      editRevision: 1,
      clauses: [{ docKey: 'TRADING_RULES', explicitConsentRequired: true }],
      reason: '调整订单规则',
    }, { skipRetry: true, idempotencyKey: 'idem-fixed' })
  })

  it('list/detail 走 GET 且不带 body；写操作走对应动词且携带幂等键', async () => {
    apiClient.get.mockResolvedValue({ items: [] })
    apiClient.put.mockResolvedValue({ docKey: 'USER_AGREEMENT' })
    apiClient.post.mockResolvedValue({ docKey: 'USER_AGREEMENT', status: 'PUBLISHED' })

    await listAgreements(undefined, { skipCache: true })
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/admin/agreements', { limit: 50 },
      { skipCache: true })
    await listAgreements('ARTICLE_ABC')
    expect(apiClient.get).toHaveBeenLastCalledWith('/api/v2/admin/agreements', { cursor: 'ARTICLE_ABC', limit: 50 }, undefined)

    await getAgreement('USER_AGREEMENT')
    expect(apiClient.get).toHaveBeenLastCalledWith('/api/v2/admin/agreements/USER_AGREEMENT',
      undefined, undefined)

    await updateAgreement('USER_AGREEMENT', { title: 'T', content: 'C', version: 'v2', editRevision: 0, reason: '更新' })
    expect(apiClient.put).toHaveBeenCalledWith('/api/v2/admin/agreements/USER_AGREEMENT',
      { title: 'T', content: 'C', version: 'v2', editRevision: 0, reason: '更新' },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })

    await publishAgreement('USER_AGREEMENT', { reason: '发布', editRevision: 2 })
    expect(apiClient.post).toHaveBeenCalledWith('/api/v2/admin/agreements/USER_AGREEMENT/publish',
      { reason: '发布', editRevision: 2 },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })

    await offlineAgreement('USER_AGREEMENT', { reason: '下线', editRevision: 3 })
    expect(apiClient.post).toHaveBeenLastCalledWith('/api/v2/admin/agreements/USER_AGREEMENT/offline',
      { reason: '下线', editRevision: 3 },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })
  })

  it('公开协议目录使用免登录 V2 接口供装修选择器读取', async () => {
    apiClient.get.mockResolvedValue({ items: [] })
    await listPublishedAgreements(undefined, { skipCache: true })
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/agreements', { limit: 100 }, { skipCache: true })
  })

  it('新建规则文章通过幂等 POST 提交，docKey 由服务端返回', async () => {
    apiClient.post.mockResolvedValue({ docKey: 'ARTICLE_ABC', status: 'DRAFT' })
    await createAgreement({ title: '规则', content: '<p>正文</p>', version: 'v1', reason: '新建规则' })
    expect(apiClient.post).toHaveBeenCalledWith('/api/v2/admin/agreements',
      { title: '规则', content: '<p>正文</p>', version: 'v1', reason: '新建规则' },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })
  })

  it('历史版本由管理端按文档键和修订 ID 分别读取', async () => {
    apiClient.get.mockResolvedValue({ items: [] })
    await listAgreementRevisions('TRADING_RULES', '018d359e-7825-7000-8000-000000000001')
    expect(apiClient.get).toHaveBeenCalledWith(
      '/api/v2/admin/agreements/TRADING_RULES/revisions',
      { cursor: '018d359e-7825-7000-8000-000000000001' }, undefined)
    await getAgreementRevision('TRADING_RULES', '018d359e-7825-7000-8000-000000000001')
    expect(apiClient.get).toHaveBeenLastCalledWith(
      '/api/v2/admin/agreements/TRADING_RULES/revisions/018d359e-7825-7000-8000-000000000001',
      undefined, undefined)
  })

  it('预约发布、状态读取与取消使用各自的管理路径', async () => {
    apiClient.get.mockResolvedValue({ schedule: null })
    apiClient.post.mockResolvedValue({ schedule: { status: 'SCHEDULED' } })
    await getAgreementSchedule('TRADING_RULES', { skipCache: true })
    expect(apiClient.get).toHaveBeenCalledWith(AGREEMENT_PATHS.schedule('TRADING_RULES'),
      undefined, { skipCache: true })
    await scheduleAgreement('TRADING_RULES', {
      editRevision: 7, effectiveAt: '2026-12-10T08:00:00Z', reason: '学期更新',
    })
    expect(apiClient.post).toHaveBeenCalledWith(AGREEMENT_PATHS.schedule('TRADING_RULES'),
      { editRevision: 7, effectiveAt: '2026-12-10T08:00:00Z', reason: '学期更新' },
      { skipRetry: true, idempotencyKey: 'idem-fixed' })
    await cancelAgreementSchedule('TRADING_RULES', '01a3261d-e000-7000-8000-000000000001',
      { reason: '撤销排期' })
    expect(apiClient.post).toHaveBeenLastCalledWith(
      AGREEMENT_PATHS.cancelSchedule('TRADING_RULES', '01a3261d-e000-7000-8000-000000000001'),
      { reason: '撤销排期' }, { skipRetry: true, idempotencyKey: 'idem-fixed' })
  })
})
