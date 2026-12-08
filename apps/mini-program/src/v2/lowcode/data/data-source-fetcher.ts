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
  /**
   * 同参数在途请求单飞：一页里多个节点绑定同一数据源时只发一次网络请求。
   * 缓存只看得见"已完成的页"，在途请求必须单独登记。
   */
  const pending = new Map<string, Promise<DataSourcePage>>()

  /**
   * 注册表里的字段名允许点号路径（如 `rider.handle`）：渲染层按 `item.rider?.handle` 读，
   * 所以投影必须还原成嵌套结构。此前直接 `source[name]` 取值，点号键永远取不到，
   * 跑腿/二手单的"发布者→骑手、买家、订单号、费用行"会静默变 undefined（2026-11-28 审查 P1-1）。
   */
  const UNSAFE_SEGMENTS: ReadonlySet<string> = new Set(['__proto__', 'prototype', 'constructor'])

  function readPath(source: Record<string, unknown>, path: string): unknown {
    let current: unknown = source
    for (const segment of path.split('.')) {
      if (UNSAFE_SEGMENTS.has(segment)) return undefined
      if (typeof current !== 'object' || current === null) return undefined
      current = (current as Record<string, unknown>)[segment]
    }
    return current
  }

  function assignPath(target: Record<string, unknown>, path: string, value: unknown): void {
    const segments = path.split('.')
    let current = target
    for (let index = 0; index < segments.length - 1; index += 1) {
      const segment = segments[index]!
      if (UNSAFE_SEGMENTS.has(segment)) return
      const existing = current[segment]
      if (existing === undefined) {
        const created: Record<string, unknown> = {}
        current[segment] = created
        current = created
        continue
      }
      // 前缀已被同层字段占用（如同时登记了 `seller` 与 `seller.nickname`）：保留先到者，不覆盖
      if (typeof existing !== 'object' || existing === null || Array.isArray(existing)) return
      current = existing as Record<string, unknown>
    }
    const last = segments[segments.length - 1]!
    if (UNSAFE_SEGMENTS.has(last)) return
    if (current[last] === undefined) current[last] = value
  }

  function projectItem(registrationFieldNames: readonly string[], item: unknown): Record<string, unknown> {
    const source = (typeof item === 'object' && item !== null ? item : {}) as Record<string, unknown>
    const projected: Record<string, unknown> = {}
    for (const name of registrationFieldNames) {
      const value = readPath(source, name)
      if (value !== undefined) assignPath(projected, name, value)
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
      const query: Record<string, string | number | undefined> = {
        cursor: opts.cursor,
        limit: opts.limit,
      }
      for (const contextParam of registration.contextParams ?? []) {
        const value = opts.context?.[contextParam.key]
        // 可选 query 参数（如搜索 q）为空时整条数据源不发请求：空关键词不是错误，
        // 也不该拿一个必然 400 的请求去撞服务端。
        if (contextParam.required === false && (typeof value !== 'string' || value.trim() === '')) {
          return { items: [], nextCursor: null, hasMore: false }
        }
        const shape = new RegExp(contextParam.pattern)
        if (typeof value !== 'string' || !shape.test(value)) {
          throw new LowcodeDataSourceError('CONTEXT_PARAM_INVALID', `数据源 ${sourceId} 缺少合法上下文参数 ${contextParam.key}`)
        }
        if (contextParam.in === 'query') {
          query[contextParam.queryParam ?? contextParam.key] = value
          continue
        }
        // 路径占位符按 pathParam（缺省=key）替换：契约参数名与前端 query 名解耦，
        // 改任一侧不互相打断（见 data-source-registry 的 pathParam 注释）。
        const placeholder = contextParam.pathParam ?? contextParam.key
        path = path.split('{' + placeholder + '}').join(encodeURIComponent(value))
      }

      // 缓存键必须把**整条查询串**算进去：limit 不同就是不同的一页，
      // 否则同一数据源先取 10 条再取 20 条会命中前者的旧页（页面拿到少一截的数据）。
      // 搜索 q 也必须进键，否则换关键词会命中上一次的结果。
      const queryKey = Object.entries(query)
        .filter(([, value]) => value !== undefined)
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([key, value]) => `${key}=${String(value)}`)
        .join('&')
      const cacheKey = sourceId + '|' + path + '|' + queryKey
      const cached = cache.get(cacheKey)
      if (cached && now() - cached.at < registration.cacheSeconds * 1000) {
        return cached.page
      }
      const inflight = pending.get(cacheKey)
      if (inflight) return inflight

      const request = (async () => {
        try {
          const raw = await transport.get(path, query)
          const fieldNames = registration.fields.map((f) => f.name).filter((name) => name !== 'items')
          const page = normalizeEnvelope(raw, fieldNames)
          cache.set(cacheKey, { at: now(), page })
          return page
        } catch (error) {
          // 注册表明确登记为“合法空态”的 HTTP 状态（目前只有钱包无账户的 404）：
          // 按空页返回并缓存，调用方不会弹“部分内容加载失败”。其他状态/网络错误照旧抛出。
          const status = (error as { httpStatus?: unknown }).httpStatus
          if (typeof status === 'number' && registration.emptyOnHttpStatus?.includes(status)) {
            const page: DataSourcePage = { items: [], nextCursor: null, hasMore: false }
            cache.set(cacheKey, { at: now(), page })
            return page
          }
          throw error
        } finally {
          // 失败也要摘除在途登记：否则一次网络错误会把该键永久钉在 rejected Promise 上。
          pending.delete(cacheKey)
        }
      })()
      pending.set(cacheKey, request)
      return request
    },
  }
}
