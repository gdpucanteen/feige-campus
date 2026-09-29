/**
 * 低代码数据源运行时取数器（阶段四，工程手册 §6.2）。
 *
 * - 未登记 sourceId 直接拒绝（Schema 不能写 URL，运行时同样不能绕过白名单）；
 * - 响应按数据源字段白名单投影后再交付渲染层（多余字段——含卖家身份等——不外流）；
 * - 游标分页 + 按 cacheSeconds 的进程内缓存；详情类数据源要求上下文参数命中白名单。
 */
import { findDataSource } from '../../../../../../packages/api-contract/src/lowcode/data-source-registry'

export class LowcodeDataSourceError extends Error {
  code: string
  constructor(code: string, message: string) {
    super(message)
    this.name = 'LowcodeDataSourceError'
    this.code = code
  }
}

export interface DataSourceTransport {
  get(path: string, query?: Record<string, string | number | undefined>): Promise<unknown>
}

export interface DataSourcePage {
  items: Record<string, unknown>[]
  nextCursor: string | null
  hasMore: boolean
}

export interface DataSourceFetchOptions {
  cursor?: string
  limit?: number
  /** 详情类数据源的上下文参数（如 activityId/listingId），键与模式受注册表约束 */
  context?: Record<string, string>
}

export function createDataSourceFetcher(
  transport: DataSourceTransport,
  options: { now?: () => number } = {},
) {
  const now = options.now ?? (() => Date.now())
  const cache = new Map<string, { at: number; page: DataSourcePage }>()

  function projectItem(registrationFieldNames: readonly string[], item: unknown): Record<string, unknown> {
    const source = (typeof item === 'object' && item !== null ? item : {}) as Record<string, unknown>
    const projected: Record<string, unknown> = {}
    for (const name of registrationFieldNames) {
      if (source[name] !== undefined) projected[name] = source[name]
    }
    return projected
  }

  function normalizeEnvelope(raw: unknown, fieldNames: readonly string[]): DataSourcePage {
    if (Array.isArray(raw)) {
      return { items: raw.map((item) => projectItem(fieldNames, item)), nextCursor: null, hasMore: false }
    }
    if (typeof raw === 'object' && raw !== null) {
      const record = raw as Record<string, unknown>
      const items = Array.isArray(record.items) ? record.items : [record]
      return {
        items: items.map((item) => projectItem(fieldNames, item)),
        nextCursor: typeof record.nextCursor === 'string' ? record.nextCursor : null,
        hasMore: record.hasMore === true,
      }
    }
    return { items: [], nextCursor: null, hasMore: false }
  }

  return {
    async fetch(sourceId: string, opts: DataSourceFetchOptions = {}): Promise<DataSourcePage> {
      const registration = findDataSource(sourceId)
      if (!registration) {
        throw new LowcodeDataSourceError('DATA_SOURCE_NOT_REGISTERED', `数据源 ${sourceId} 未在白名单登记，拒绝取数`)
      }

      let path = registration.provider.path
      for (const contextParam of registration.contextParams ?? []) {
        const value = opts.context?.[contextParam.key]
        const shape = new RegExp(contextParam.pattern)
        if (typeof value !== 'string' || !shape.test(value)) {
          throw new LowcodeDataSourceError('CONTEXT_PARAM_INVALID', `数据源 ${sourceId} 缺少合法上下文参数 ${contextParam.key}`)
        }
        path = path.split('{' + contextParam.key + '}').join(encodeURIComponent(value))
      }

      const cacheKey = sourceId + '|' + path + '|' + (opts.cursor ?? '')
      const cached = cache.get(cacheKey)
      if (cached && now() - cached.at < registration.cacheSeconds * 1000) {
        return cached.page
      }

      const query: Record<string, string | number | undefined> = {
        cursor: opts.cursor,
        limit: opts.limit,
      }
      const raw = await transport.get(path, query)
      const fieldNames = registration.fields.map((f) => f.name).filter((name) => name !== 'items')
      const page = normalizeEnvelope(raw, fieldNames)
      cache.set(cacheKey, { at: now(), page })
      return page
    },
  }
}
