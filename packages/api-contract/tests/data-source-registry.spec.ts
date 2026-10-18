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
  it('首期 4 个数据源全部登记且提供方只允许 GET /api/v2/**', () => {
    expect(LOWCODE_DATA_SOURCES.map((s) => s.sourceId)).toEqual([
      'ds-activity-list', 'ds-activity-detail', 'ds-product-summary', 'ds-product-list',
    ])
    for (const source of LOWCODE_DATA_SOURCES) {
      expect(source.provider.method).toBe('get')
      expect(source.provider.path.startsWith('/api/v2/')).toBe(true)
      expect(source.scope).toBe('tenant')
      expect(source.fields.length).toBeGreaterThan(3)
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
