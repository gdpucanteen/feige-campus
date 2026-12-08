/**
 * 低代码数据源白名单契约测试（工程手册 §6.2 / §6.4）。
 * 钉住：数据源登记面与真实契约 DTO 一致、未登记 sourceId 拒绝、
 * 白名单外字段拒绝、模板绑定全部合法。
 */
import { describe, expect, it } from 'vitest'
import {
  findDataSource,
  LOWCODE_DATA_SOURCES,
  validateSchemaDataSources,
} from '../src/lowcode/data-source-registry'
import { instantiateTemplate } from '../src/lowcode/templates'
import { TRANSACTION_ENTRY_IDENTITY_SOURCES } from '../src/lowcode/page-schema-v3'
import type { LowcodePageSchemaV3 } from '../src/lowcode/page-schema-v3'

function schemaWithBindings(bindings: unknown): LowcodePageSchemaV3 {
  return { dataBindings: bindings } as unknown as LowcodePageSchemaV3
}

describe('数据源注册表', () => {
  it('31 个数据源全部登记且提供方只允许 GET /api/v2/**', () => {
    expect(LOWCODE_DATA_SOURCES.map((s) => s.sourceId)).toEqual([
      'ds-activity-list', 'ds-activity-detail', 'ds-product-summary', 'ds-product-list',
      'ds-content-feed', 'ds-search-contents', 'ds-search-users', 'ds-search-goods', 'ds-content-detail', 'ds-content-comments',
      'ds-dm-conversations', 'ds-dm-messages',
      'ds-notifications', 'ds-favorite-folders', 'ds-address-book', 'ds-topics', 'ds-topic-feed',
      'ds-user-profile', 'ds-user-contents', 'ds-user-listings',
      'ds-wallet', 'ds-withdrawal-capability', 'ds-wallet-ledger', 'ds-invite-summary', 'ds-feedback-list',
      'ds-errand-orders',
      'ds-secondhand-orders',
      'ds-rider-profile', 'ds-rider-eligibility', 'ds-rider-earnings',
      'ds-profile-privacy',
    ])
    for (const source of LOWCODE_DATA_SOURCES) {
      expect(source.provider.method).toBe('get')
      expect(source.provider.path.startsWith('/api/v2/')).toBe(true)
      expect(source.scope).toBe('tenant')
      expect(source.fields.length).toBeGreaterThanOrEqual(source.sourceId === 'ds-withdrawal-capability' ? 3 : 4)
    }
  })

  it('字段白名单与真实契约 DTO 对齐（活动含 endsAt，商品含 mediaIds/priceAmountMinor）', () => {
    const activity = findDataSource('ds-activity-list')!
    expect(activity.fields.map((f) => f.name)).toContain('endsAt')
    expect(activity.pagination).toBe('cursor')

    const product = findDataSource('ds-product-summary')!
    const names = product.fields.map((f) => f.name)
    expect(names).toContain('mediaIds')
    expect(names).toContain('priceAmountMinor')
    // 卖家真实身份字段不进低代码白名单（脱敏面）
    expect(names).not.toContain('seller')
    expect(product.desensitization).toBe('masked')
    expect(product.contextParams?.map((c) => c.key)).toEqual(['listingId'])
  })

  it('钱包/邀请/反馈四条源与真实响应 DTO 对齐（金额分单位、邀请码可空、回复可见）', () => {
    const wallet = findDataSource('ds-wallet')!
    expect(wallet.provider.path).toBe('/api/v2/wallet')
    expect(wallet.pagination).toBe('none')
    expect(wallet.fields.map((f) => f.name)).toEqual([
      'accountId', 'currency', 'availableAmountMinor', 'frozenAmountMinor', 'updatedAt',
    ])
    expect(wallet.desensitization).toBe('masked')
    // 首笔资金事实前钱包无账户，服务端 GET 返回 404；该状态在注册表登记为合法空态。
    expect(wallet.emptyOnHttpStatus).toEqual([404])

    const ledger = findDataSource('ds-wallet-ledger')!
    expect(ledger.provider.path).toBe('/api/v2/wallet/ledger')
    expect(ledger.pagination).toBe('cursor')
    const ledgerNames = ledger.fields.map((f) => f.name)
    expect(ledgerNames).toContain('direction')
    expect(ledgerNames).toContain('balanceAfterMinor')
    expect(ledgerNames).toContain('nextCursor')

    const invite = findDataSource('ds-invite-summary')!
    expect(invite.provider.path).toBe('/api/v2/invites/me')
    expect(invite.fields.find((f) => f.name === 'code')?.type).toBe('object')
    expect(invite.fields.find((f) => f.name === 'tiers')?.type).toBe('array')

    const feedback = findDataSource('ds-feedback-list')!
    expect(feedback.provider.path).toBe('/api/v2/feedback')
    expect(feedback.pagination).toBe('cursor')
    expect(feedback.fields.map((f) => f.name)).toContain('reply')
    expect(feedback.fields.map((f) => f.name)).toContain('repliedAt')
    // 四源都只靠服务端身份上下文取数，不接受任何租户/用户入参。
    for (const source of [wallet, ledger, invite, feedback]) {
      expect(source.contextParams ?? []).toEqual([])
      expect(source.scope).toBe('tenant')
    }

    // 骑手没有档案行时 GET /riders/me 返回 404；该状态是合法空态，不能弹失败横幅。
    const riderProfile = findDataSource('ds-rider-profile')!
    expect(riderProfile.emptyOnHttpStatus).toEqual([404])
    expect(riderProfile.failureState).toBe('empty')
  })

  it('搜索数据源的 q 来自表单、走 query、可空（空关键词不发请求）', () => {
    const search = findDataSource('ds-search-contents')!
    expect(search.provider.path).toBe('/api/v2/search/contents')
    expect(search.pagination).toBe('cursor')
    expect(search.contextParams?.map((c) => ({ key: c.key, source: c.source, in: c.in, required: c.required })))
      .toEqual([{ key: 'q', source: 'form', in: 'query', required: false }])
    // 搜索与详情类数据源的上下文来源必须分开：详情页路由参数不能混进搜索，搜索表单值也不能查详情。
    expect(search.contextParams?.[0].source).not.toBe('route')
    expect(findDataSource('ds-activity-detail')!.contextParams?.[0].source).toBeUndefined()
  })

  it('聚合搜索：同一个表单 q 分别映射到用户 query、商品 keyword，空关键词同样可空', () => {
    const users = findDataSource('ds-search-users')!
    expect(users.provider.path).toBe('/api/v2/users')
    expect(users.contextParams?.[0]).toMatchObject({ key: 'q', queryParam: 'query', source: 'form', in: 'query', required: false })
    expect(users.fields.map((f) => f.name)).toEqual(['items', 'userId', 'handle', 'nextCursor', 'hasMore'])

    const goods = findDataSource('ds-search-goods')!
    expect(goods.provider.path).toBe('/api/v2/secondhand/listings')
    expect(goods.contextParams?.[0]).toMatchObject({ key: 'q', queryParam: 'keyword', source: 'form', in: 'query', required: false })
  })

  it('二手订单源带上交易节点两格：举证截止与到账期（缺一格，低代码声明了也过不了 precheck）', () => {
    const orders = findDataSource('ds-secondhand-orders')!
    const names = orders.fields.map((f) => f.name)
    expect(names).toContain('arbitrationState')
    expect(names).toContain('evidenceDeadline')
    expect(names).toContain('payoutHoldUntil')
    expect(names).toContain('autoConfirmDeadlineAt')
    expect(names).toContain('paymentDeadlineAt')
    expect(names).toContain('shipmentDeadlineAt')
    expect(names).toContain('autoReleaseDeadlineAt')
  })

  it('骑手入驻三数据源：单对象、无分页、404 归空，字段与契约 DTO 对齐', () => {
    const profile = findDataSource('ds-rider-profile')!
    expect(profile.provider).toEqual({ method: 'get', path: '/api/v2/errand/riders/me' })
    expect(profile.pagination).toBe('none')
    expect(profile.failureState).toBe('empty')
    expect(profile.fields.map((f) => f.name)).toEqual([
      'userId', 'state', 'online', 'serviceAreas', 'vehicleType', 'completedCount', 'positiveRateBps', 'updatedAt',
    ])

    const eligibility = findDataSource('ds-rider-eligibility')!
    expect(eligibility.provider.path).toBe('/api/v2/errand/riders/me/eligibility')
    expect(eligibility.pagination).toBe('none')
    expect(eligibility.failureState).toBe('error')
    expect(eligibility.fields.map((f) => f.name)).toEqual([
      'eligible', 'denialCodes', 'reasons', 'requiredDocuments', 'submittedDocuments',
      'acceptedTermsVersion', 'riderTermsVersion', 'deniedReason', 'evaluatedAt',
    ])

    const earnings = findDataSource('ds-rider-earnings')!
    expect(earnings.provider.path).toBe('/api/v2/errand/riders/me/earnings')
    expect(earnings.pagination).toBe('none')
    expect(earnings.fields.map((f) => f.name)).toEqual(['today', 'week', 'month', 'lifetime'])
  })

  it('未登记 sourceId 被拒绝（含 URL 形态）', () => {
    const issues = validateSchemaDataSources(schemaWithBindings([
      { sourceId: 'ds-unknown', targetNodeId: 'n1', fieldMapping: [] },
      { sourceId: 'https://evil.example.com/api', targetNodeId: 'n1', fieldMapping: [] },
    ]))
    expect(issues.filter((i) => i.code === 'DATA_SOURCE_NOT_REGISTERED')).toHaveLength(2)
  })

  it('白名单外字段被拒绝，白名单内字段（含点分子路径）放行', () => {
    const issues = validateSchemaDataSources(schemaWithBindings([
      { sourceId: 'ds-product-summary', targetNodeId: 'n1', fieldMapping: [{ from: 'seller', to: 'props.x' }] },
      { sourceId: 'ds-activity-list', targetNodeId: 'n1', fieldMapping: [{ from: 'internalNotes', to: 'props.y' }] },
      { sourceId: 'ds-activity-list', targetNodeId: 'n1', fieldMapping: [{ from: 'endsAt', to: 'props.endsAt' }] },
    ]))
    expect(issues).toHaveLength(2)
    expect(issues.every((i) => i.code === 'DATA_SOURCE_FIELD_FORBIDDEN')).toBe(true)
    expect(issues[0].message).toContain('ds-product-summary')
  })

  it('交易入口的身份来源必须在白名单登记（写错一个 sourceId 就静默失效 = fail-open）', () => {
    // 身份表在 page-schema-v3 里是以字符串硬编码的（避免与注册表循环依赖），
    // 所以取值必须在这里与注册表对账：降级判据靠它，打错字就是"该降级时不降级"。
    for (const [entryType, sourceId] of Object.entries(TRANSACTION_ENTRY_IDENTITY_SOURCES)) {
      const registration = findDataSource(sourceId)
      expect(registration, `${entryType} → ${sourceId} 未登记`).not.toBeNull()
      // 身份来源必须是"详情类"：带上下文参数、不分页——列表类来源不构成页面身份
      expect(registration!.contextParams?.length ?? 0).toBeGreaterThan(0)
      expect(registration!.pagination).toBe('none')
    }
  })

  it('三模板的全部绑定通过数据源白名单校验', () => {
    for (const key of ['campus-home-v1', 'activity-detail-v1', 'product-detail-v1']) {
      const issues = validateSchemaDataSources(instantiateTemplate(key))
      expect(issues, key).toEqual([])
    }
  })
})
