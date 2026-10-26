/**
 * 低代码数据源白名单注册表（阶段四，工程手册 §6.2）。
 *
 * - Schema 只能绑定登记的 sourceId 和字段路径，不允许写 URL；本注册表是唯一登记处；
 * - 字段白名单从真实 V2 契约 DTO 派生（UserActivity / SecondhandListing），不是自造形状；
 * - 提供方只允许 GET 的 /api/v2/** 端点；tenant 范围由服务端身份上下文决定，
 *   注册表不携带也不接受任何租户入参；
 * - validateSchemaDataSources 供发布前校验与模板自检复用。
 */
import type { components } from '../../generated/typescript/schema'
import type { LowcodeSchemaIssue } from './page-schema-v3'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export type LowcodeDataSourceFieldType = 'string' | 'number' | 'boolean' | 'array' | 'object'

export interface LowcodeDataSourceField {
  name: string
  type: LowcodeDataSourceFieldType
  description?: string
}

export interface LowcodeDataSourceContextParam {
  key: string
  pattern: string
  /** 后端契约路径占位符名；缺省 = key。与 key 解耦（运行时 query 名可不同于后端路径参数名）。 */
  pathParam?: string
}

export interface LowcodeDataSourceRegistration {
  sourceId: string
  displayName: string
  /** 服务端提供方：仅允许 GET 的 /api/v2/** 端点；{key} 为上下文参数占位 */
  provider: { method: 'get'; path: string }
  /** 数据范围永远来自服务端身份上下文，此处只是事实标注 */
  scope: 'tenant'
  pagination: 'cursor' | 'none'
  cacheSeconds: number
  desensitization: 'public' | 'masked'
  supportedTargets: readonly ('h5' | 'mini-program')[]
  failureState: 'empty' | 'error'
  /** 字段白名单：fieldMapping.from 必须精确命中或为其点分子路径 */
  fields: readonly LowcodeDataSourceField[]
  /** 上下文参数白名单（详情类数据源） */
  contextParams?: readonly LowcodeDataSourceContextParam[]
}

const ACTIVITY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 UserActivity）' },
  { name: 'id', type: 'string' },
  { name: 'tenantId', type: 'string' },
  { name: 'title', type: 'string' },
  { name: 'description', type: 'string' },
  { name: 'state', type: 'string' },
  { name: 'capacity', type: 'number' },
  { name: 'ticketAmountMinor', type: 'number' },
  { name: 'currency', type: 'string' },
  { name: 'startsAt', type: 'string' },
  { name: 'endsAt', type: 'string' },
]

const LISTING_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 SecondhandListing）' },
  { name: 'id', type: 'string' },
  { name: 'title', type: 'string' },
  { name: 'description', type: 'string' },
  { name: 'conditionLevel', type: 'string' },
  { name: 'priceAmountMinor', type: 'number' },
  { name: 'currency', type: 'string' },
  { name: 'category', type: 'string' },
  { name: 'mediaIds', type: 'array' },
  { name: 'state', type: 'string' },
  { name: 'viewCount', type: 'number' },
  { name: 'wantCount', type: 'number' },
  { name: 'createdAt', type: 'string' },
  { name: 'anonymous', type: 'boolean' },
]

/** 首期数据源白名单（4 个，全部映射真实 V2 契约端点）。 */
export const LOWCODE_DATA_SOURCES: readonly LowcodeDataSourceRegistration[] = [
  {
    sourceId: 'ds-activity-list',
    displayName: '活动列表',
    provider: { method: 'get', path: '/api/v2/activities' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'public',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: ACTIVITY_FIELDS,
  },
  {
    sourceId: 'ds-activity-detail',
    displayName: '活动详情',
    provider: { method: 'get', path: '/api/v2/activities/{activityId}' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'public',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: ACTIVITY_FIELDS,
    contextParams: [{ key: 'activityId', pattern: '^[A-Za-z0-9-]{10,64}$' }],
  },
  {
    sourceId: 'ds-product-summary',
    displayName: '商品详情摘要',
    // 契约路径占位符为 {id}（openapi /api/v2/secondhand/listings/{id}）；运行时上下文键为 listingId，
    // 经 pathParam 显式解耦（契约参数名 ≠ 前端 query 参数名，改任一侧不互相打断）。
    provider: { method: 'get', path: '/api/v2/secondhand/listings/{id}' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: LISTING_FIELDS,
    contextParams: [{ key: 'listingId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-product-list',
    displayName: '在售商品列表',
    provider: { method: 'get', path: '/api/v2/secondhand/listings' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: LISTING_FIELDS,
  },
]

export function findDataSource(sourceId: string): LowcodeDataSourceRegistration | null {
  return LOWCODE_DATA_SOURCES.find((s) => s.sourceId === sourceId) ?? null
}

function fieldAllowed(registration: LowcodeDataSourceRegistration, from: string): boolean {
  return registration.fields.some((f) => from === f.name || from.startsWith(`${f.name}.`))
}

/** 发布前/模板自检：sourceId 必须已登记，fieldMapping.from 必须在字段白名单内。 */
export function validateSchemaDataSources(schema: LowcodePageSchemaV3): LowcodeSchemaIssue[] {
  const issues: LowcodeSchemaIssue[] = []
  for (const [index, binding] of (schema.dataBindings ?? []).entries()) {
    const p = `dataBindings[${index}]`
    const sourceId = String(binding.sourceId)
    const registration = findDataSource(sourceId)
    if (!registration) {
      issues.push({ code: 'DATA_SOURCE_NOT_REGISTERED', path: `${p}.sourceId`, message: `数据源 "${sourceId}" 未在白名单登记；Schema 不允许引用 URL 或未登记数据源`, messageKey: 'validationMsgs.dataSourceNotRegistered', messageParams: { source: sourceId }})
      continue
    }
    for (const [mi, mapping] of ((binding.fieldMapping ?? []) as readonly { from: string; to: string }[]).entries()) {
      if (!fieldAllowed(registration, String(mapping.from))) {
        issues.push({
          code: 'DATA_SOURCE_FIELD_FORBIDDEN',
          path: `${p}.fieldMapping[${mi}].from`,
          message: `字段 "${String(mapping.from)}" 不在数据源 ${sourceId} 白名单 [${registration.fields.map((f) => f.name).join(', ')}] 内`,
          messageKey: 'validationMsgs.dataSourceFieldForbidden',
          messageParams: { field: String(mapping.from), source: sourceId, fields: registration.fields.map((f) => f.name).join(', ') },
        })
      }
    }
  }
  return issues
}
