/**
 * 低代码运行时页面存储（阶段五，工程手册 §7.4）。
 *
 * 语义钉住：
 *  - 每次生命周期检查都重新拉取（发布后秒级到分钟级在下一次请求/页面进入可见）；
 *  - 拉取成功且通过校验 → 成为"最近一次已验证有效版本"；
 *  - 拉取失败或内容未过校验 → 回退最近一次已验证有效版本（fallback-stale）；
 *  - 首次加载即失败 → 安全兜底（fallback-safe），绝不静默展示编造内容；
 *  - 校验维度：Schema v3 形状 + 组件注册表红线（数据源/路由白名单由发布侧保证，
 *    运行时按离线红线复核，防发布后注册表变更）。
 */
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { checkSchemaAgainstRegistry } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { validateLowcodePageSchema, type LowcodeSchemaIssue } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface LowcodeRuntimeResponse {
  pageKey: string
  releaseId: string
  revision: number
  schema: string
  publishedAt: string
}

export interface RuntimeTransport {
  getRuntimePage(pageKey: string): Promise<LowcodeRuntimeResponse>
}

export type RuntimeLoadStatus = 'loaded' | 'fallback-stale' | 'fallback-safe'

export interface RuntimeLoadResult {
  status: RuntimeLoadStatus
  pageKey: string
  /** loaded = 新 releaseId；fallback-stale = 旧 releaseId；fallback-safe = null */
  releaseId: string | null
  page: LowcodePageSchemaV3 | null
  issues: LowcodeSchemaIssue[]
  error?: string
}

export interface RuntimePageStore {
  fetch(pageKey: string): Promise<RuntimeLoadResult>
  /** 最近一次已验证有效版本（无则 null）。 */
  lastVerified(pageKey: string): { releaseId: string; page: LowcodePageSchemaV3 } | null
}

export function createRuntimePageStore(transport: RuntimeTransport): RuntimePageStore {
  const verified = new Map<string, { releaseId: string; page: LowcodePageSchemaV3 }>()

  function staleResult(pageKey: string, issues: LowcodeSchemaIssue[], error?: string): RuntimeLoadResult {
    const good = verified.get(pageKey)
    if (good) {
      return { status: 'fallback-stale', pageKey, releaseId: good.releaseId, page: good.page, issues, error }
    }
    return { status: 'fallback-safe', pageKey, releaseId: null, page: null, issues, error }
  }

  return {
    lastVerified(pageKey: string) {
      return verified.get(pageKey) ?? null
    },

    async fetch(pageKey: string): Promise<RuntimeLoadResult> {
      let response: LowcodeRuntimeResponse
      try {
        response = await transport.getRuntimePage(pageKey)
      } catch (error) {
        return staleResult(pageKey, [], `运行时拉取失败：${(error as Error).message}`)
      }

      if (!response || typeof response.schema !== 'string' || typeof response.releaseId !== 'string') {
        return staleResult(pageKey, [], '运行时响应形状不合法')
      }

      let parsed: unknown
      try {
        parsed = JSON.parse(response.schema)
      } catch {
        return staleResult(pageKey, [], '页面 Schema 不是合法 JSON')
      }

      const issues: LowcodeSchemaIssue[] = []
      const structural = validateLowcodePageSchema(parsed)
      if (!structural.ok) issues.push(...structural.issues)
      else {
        const { blocking } = checkSchemaAgainstRegistry(structural.value)
        issues.push(...blocking)
      }
      if (issues.length > 0) {
        return staleResult(pageKey, issues, '页面 Schema 未通过运行时校验')
      }

      const page = structural.ok ? structural.value : null
      if (page === null || page.pageKey !== pageKey) {
        return staleResult(pageKey, issues, '页面标识与请求不一致')
      }

      const current = verified.get(pageKey)
      if (current === undefined || current.releaseId !== response.releaseId) {
        verified.set(pageKey, { releaseId: response.releaseId, page })
      }
      return { status: 'loaded', pageKey, releaseId: response.releaseId, page, issues: [] }
    },
  }
}
