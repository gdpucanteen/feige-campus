/**
 * 低代码页面运行时组合式（阶段六）。
 *
 * 把运行时存储（§7.4 取数/降级）、数据源取数器（白名单投影）、动作执行器（白名单分发）
 * 串成页面级链路：加载 → 数据绑定 overlay → 渲染 → 动作。
 * 失败全部可见：Schema 问题、渲染问题、数据错误分别上报，不静默吞掉。
 * 取数失败的兜底是**分级的**：装饰数据（推荐列表）失败只留空、保留内容；
 * 交易入口的身份来源失败则把入口降级为不可用态——不给用户一个还能点的假按钮。
 */
import { computed, ref } from 'vue'
import type { components } from '@api-schema'
import { findDataSource } from '../../../../../../packages/api-contract/src/lowcode/data-source-registry'
import { createActionRunner, type ActionPlatform, type ActionResult } from '../action/action-executor'
import { createDataSourceFetcher, type DataSourceTransport } from '../data/data-source-fetcher'
import { createRuntimePageStore, type RuntimeTransport } from '../runtime/runtime-page-store'
import { applyOverlaysToNodes, type DegradePlan, type OverlayMap } from './apply-overlays'
import type { LowcodeThemeTokens } from './tokens'
import { resolveThemeTokens } from './theme'
import { TRANSACTION_ENTRY_IDENTITY_SOURCES } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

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

  /** 区域装配：overlay 注入交给 applyOverlaysToNodes（**任意深度**，见模块注释）。
   *  3.1 容器子节点原先不经过这里 ⇒ 容器内被绑定的节点渲染时拿不到数据。 */
  function buildRegions(schema: LowcodePageSchemaV3, overlays: OverlayMap, degrade?: DegradePlan): BoundRegionView[] {
    return schema.regions.map((region) => ({
      id: region.id,
      layout: region.layout as BoundRegionView['layout'],
      nodes: applyOverlaysToNodes(region.nodes, overlays, degrade).map((node) => ({ node })),
    }))
  }

  /**
   * 失能降级计划（CT-B2）：交易入口的身份来源**本页已绑定且取数失败**时，入口与其绑定目标一起
   * 降级为不可用态——否则用户点下去看似发起报名/购买，身份却根本没取到，主体展示位还在放模板占位。
   *
   * 两个不下手的边界（别扩大化）：来源未在本页绑定 ⇒ 静态入口，保持武装；
   * 装饰来源（推荐列表）失败 ⇒ 不连带关闭报名/购买入口。
   */
  function buildDegradePlan(
    schema: LowcodePageSchemaV3,
    boundSourceIds: ReadonlySet<string>,
    failedSourceIds: ReadonlySet<string>,
  ): DegradePlan | undefined {
    const entryTypes = new Set<string>()
    const targetNodeIds = new Set<string>()
    for (const [entryType, identitySource] of Object.entries(TRANSACTION_ENTRY_IDENTITY_SOURCES)) {
      if (!boundSourceIds.has(identitySource) || !failedSourceIds.has(identitySource)) continue
      entryTypes.add(entryType)
      for (const binding of schema.dataBindings ?? []) {
        if (String(binding.sourceId) === identitySource) targetNodeIds.add(String(binding.targetNodeId))
      }
    }
    return entryTypes.size === 0 ? undefined : { entryTypes, targetNodeIds }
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
    const boundSourceIds = new Set<string>()
    const failedSourceIds = new Set<string>()
    await Promise.all((schema.dataBindings ?? []).map(async (binding) => {
      const sourceId = String(binding.sourceId)
      boundSourceIds.add(sourceId)
      try {
        const result = await fetcher.fetch(sourceId, { context: pickContext(sourceId) })
        const overlay = overlays.get(String(binding.targetNodeId)) ?? {}
        for (const mapping of (binding.fieldMapping ?? []) as readonly { from: string; to: string }[]) {
          const toKey = String(mapping.to).startsWith('props.')
            ? String(mapping.to).slice('props.'.length)
            : String(mapping.to)
          overlay[toKey] = mapping.from === 'items' ? result.items : result.items[0]?.[String(mapping.from)]
        }
        overlays.set(String(binding.targetNodeId), overlay)
      } catch (error) {
        failedSourceIds.add(sourceId)
        // 领域错误（LowcodeDataSourceError）携带稳定错误码：带码前缀便于诊断与测试定位
        const code = (error as { code?: string }).code
        const message = (error as Error).message
        errors.push(`${sourceId}: ${code ? `[${code}] ` : ''}${message}`)
      }
    }))
    loadingData.value = false
    dataErrors.value = errors
    regions.value = buildRegions(schema, overlays, buildDegradePlan(schema, boundSourceIds, failedSourceIds))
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
