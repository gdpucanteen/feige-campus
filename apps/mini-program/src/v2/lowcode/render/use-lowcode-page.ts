/**
 * 低代码页面运行时组合式（阶段六）。
 *
 * 把运行时存储（§7.4 取数/降级）、数据源取数器（白名单投影）、动作执行器（白名单分发）
 * 串成页面级链路：加载 → 数据绑定 overlay → 渲染 → 动作。
 * 失败全部可见：Schema 问题、渲染问题、数据错误分别上报，不静默吞掉。
 */
import { computed, ref } from 'vue'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { findDataSource } from '../../../../../../packages/api-contract/src/lowcode/data-source-registry'
import type { LowcodeVisibleWhenCondition } from '../../../../../../packages/api-contract/src/lowcode/visible-when'
import { isConditionMet } from '../../../../../../packages/api-contract/src/lowcode/visible-when'
import { createActionRunner, type ActionPlatform, type ActionResult } from '../action/action-executor'
import { createDataSourceFetcher, type DataSourceTransport } from '../data/data-source-fetcher'
import { createRuntimePageStore, type RuntimeTransport } from '../runtime/runtime-page-store'
import type { LowcodeThemeTokens } from './tokens'
import { resolveThemeTokens } from './theme'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']
type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

export interface LowcodePageDeps {
  transport: RuntimeTransport
  dataTransport: DataSourceTransport
  platform: ActionPlatform
  /** 路由查询参数（详情类数据源上下文的唯一来源，如 activityId/listingId） */
  routeContext?: Record<string, string>
  /** 覆盖主题；缺省按 schema.themeRef 解析 */
  themeRef?: string
}

export interface BoundNodeView {
  node: LowcodeComponentNode
}

export interface BoundRegionView {
  id: string
  layout?: { type?: string; gap?: { value: number; unit: string }; columns?: number } & Record<string, unknown>
  nodes: BoundNodeView[]
}

export type LowcodePageStatus = 'loading' | 'loaded' | 'fallback-stale' | 'fallback-safe'

export function useLowcodePage(pageKey: string, deps: LowcodePageDeps) {
  const store = createRuntimePageStore(deps.transport)
  const fetcher = createDataSourceFetcher(deps.dataTransport)

  const status = ref<LowcodePageStatus>('loading')
  const releaseId = ref<string | null>(null)
  const page = ref<LowcodePageSchemaV3 | null>(null)
  const regions = ref<BoundRegionView[]>([])
  const dataErrors = ref<string[]>([])
  const renderIssues = ref<string[]>([])
  const loadingData = ref(false)

  const theme = computed<LowcodeThemeTokens>(() => resolveThemeTokens(deps.themeRef ?? page.value?.themeRef))

  let runner: ReturnType<typeof createActionRunner> | null = null

  function buildRegions(schema: LowcodePageSchemaV3, overlays: Map<string, Record<string, unknown>>): BoundRegionView[] {
    return schema.regions.map((region) => ({
      id: region.id,
      layout: region.layout as BoundRegionView['layout'],
      nodes: region.nodes
        .map((node) => {
          const overlay = overlays.get(String(node.id))
          const baseProps = (node.props && typeof node.props === 'object' ? node.props : {}) as Record<string, unknown>
          if (!overlay) return { node }
          const merged = { ...node, props: { ...baseProps, ...overlay } }
          // visibleWhen（条件显隐）：数据已注入时对合并 props 求值，不成立即从本次渲染剔除。
          // fail-open 边界：数据未达（overlay 缺席 = 绑定失败/加载中/未绑定）一律保留——
          // 数据故障不放大成内容缺失（求值语义见 visible-when.ts 模块注释）。
          const condition = node.visibleWhen as LowcodeVisibleWhenCondition | null | undefined
          if (!condition) return { node: merged }
          return isConditionMet(condition, merged.props as Record<string, unknown>) ? { node: merged } : null
        })
        .filter((entry): entry is { node: LowcodeComponentNode } => entry !== null),
    }))
  }

  function pickContext(sourceId: string): Record<string, string> {
    const registration = findDataSource(sourceId)
    const context: Record<string, string> = {}
    for (const contextParam of registration?.contextParams ?? []) {
      const value = deps.routeContext?.[contextParam.key]
      if (value !== undefined) context[contextParam.key] = value
    }
    return context
  }

  async function loadData(schema: LowcodePageSchemaV3): Promise<void> {
    if ((schema.dataBindings ?? []).length === 0) {
      dataErrors.value = []
      regions.value = buildRegions(schema, new Map())
      return
    }
    loadingData.value = true
    const errors: string[] = []
    const overlays = new Map<string, Record<string, unknown>>()
    await Promise.all((schema.dataBindings ?? []).map(async (binding) => {
      try {
        const result = await fetcher.fetch(String(binding.sourceId), { context: pickContext(String(binding.sourceId)) })
        const overlay = overlays.get(String(binding.targetNodeId)) ?? {}
        for (const mapping of (binding.fieldMapping ?? []) as readonly { from: string; to: string }[]) {
          const toKey = String(mapping.to).startsWith('props.')
            ? String(mapping.to).slice('props.'.length)
            : String(mapping.to)
          overlay[toKey] = mapping.from === 'items' ? result.items : result.items[0]?.[String(mapping.from)]
        }
        overlays.set(String(binding.targetNodeId), overlay)
      } catch (error) {
        // 领域错误（LowcodeDataSourceError）携带稳定错误码：带码前缀便于诊断与测试定位
        const code = (error as { code?: string }).code
        const message = (error as Error).message
        errors.push(`${String(binding.sourceId)}: ${code ? `[${code}] ` : ''}${message}`)
      }
    }))
    loadingData.value = false
    dataErrors.value = errors
    regions.value = buildRegions(schema, overlays)
  }

  async function refresh(): Promise<void> {
    const result = await store.fetch(pageKey)
    status.value = result.status
    releaseId.value = result.releaseId
    renderIssues.value = result.issues.map((issue) => `[${issue.code}] ${issue.message}`)
    if (result.error !== undefined && result.status !== 'loaded') {
      renderIssues.value.unshift(result.error)
    }
    page.value = result.page
    runner = result.page ? createActionRunner(result.page, deps.platform) : null
    if (result.page) {
      await loadData(result.page)
    } else {
      regions.value = []
      dataErrors.value = []
    }
  }

  function runAction(actionId: string): ActionResult | null {
    return runner?.run(actionId) ?? null
  }

  function reportRenderIssue(issue: { kind: string; message: string }): void {
    renderIssues.value.push(`[${issue.kind}] ${issue.message}`)
  }

  return {
    status, releaseId, page, theme, regions, dataErrors, renderIssues, loadingData,
    refresh, runAction, reportRenderIssue,
  }
}
