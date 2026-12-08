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
import { LOWCODE_SCHEMA_LIMITS, TRANSACTION_ENTRY_IDENTITY_SOURCES } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']
type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

export interface LowcodePageDeps {
  transport: RuntimeTransport
  dataTransport: DataSourceTransport
  /**
   * 动作执行平台：宿主提供除表单收集外的全部能力；
   * getFormValues 由本组合式自动补上（读取 formValues），宿主无需关心。
   */
  platform: Omit<ActionPlatform, 'getFormValues'>
  /** 路由查询参数（详情类数据源上下文的唯一来源，如 activityId/listingId） */
  routeContext?: Record<string, string>
  /** 覆盖主题；缺省按 schema.themeRef 解析 */
  themeRef?: string
  /**
   * 渲染问题上报钩子。宿主页应传入 {@link reportRenderError}（POST /api/v2/client/errors，
   * errorType=RENDER_ERROR）；单测可注入假函数，且不强行引入 Taro 依赖。
   */
  onRenderIssue?: (issue: { kind: string; message: string }, context: { pageKey: string; releaseId: string | null }) => void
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

/**
 * 渲染端健壮性上限（第十四轮，2026-10-25）。
 *
 * schema 校验层已有发布入口限制（MAX_NODES_PER_REGION=100、MAX_NODE_DEPTH=4），
 * 但运行时渲染的是 runtime 端点返回的内容——一旦出现校验被绕过/脏数据/被篡改的超限
 * schema，渲染端此前会**无上限递归渲染**直接拖垮页面。这里给渲染端独立的宽松上限：
 * 超出即截断渲染 + 埋点 + issue 可见上报（失败可见，不崩溃、不静默吞）。
 */
export const LOWCODE_RENDER_LIMITS = {
  /**
   * 渲染端总节点上限：与契约 MAX_NODES_TOTAL 同源，避免“发布校验通过 1000 节点、
   * 线上只渲染 500”这种合法页面被静默截断。渲染端仍需独立防线，但不再比契约更严。
   */
  MAX_RENDER_NODES: LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL,
  /** 渲染端嵌套深度上限（容错余量：schema 校验 4，预览草稿编辑中可能临时更深） */
  MAX_RENDER_DEPTH: 8,
}

export interface RenderShape {
  count: number
  depth: number
}

/** 轻量扫描节点树：总节点数 + 最大深度（不依赖完整 schema 校验，渲染前快检）。 */
export function scanRenderShape(schema: LowcodePageSchemaV3): RenderShape {
  let count = 0
  let maxDepth = 0
  const walk = (nodes: readonly LowcodeComponentNode[], depth: number): void => {
    if (depth > maxDepth) maxDepth = depth
    for (const node of nodes) {
      count += 1
      if (Array.isArray((node as { nodes?: unknown }).nodes)) {
        walk((node as { nodes: LowcodeComponentNode[] }).nodes, depth + 1)
      }
    }
  }
  for (const region of schema.regions ?? []) {
    walk(region.nodes ?? [], 1)
  }
  return { count, depth: maxDepth }
}

/** 渲染前裁剪：把超出上限的节点从 regions 中移除（保持剩余结构完整）。 */
export function truncateSchemaForRender(schema: LowcodePageSchemaV3, limits: typeof LOWCODE_RENDER_LIMITS): LowcodePageSchemaV3 {
  let remaining = limits.MAX_RENDER_NODES
  const prune = (nodes: LowcodeComponentNode[], depth: number): LowcodeComponentNode[] => {
    if (remaining <= 0 || depth > limits.MAX_RENDER_DEPTH) return []
    const kept: LowcodeComponentNode[] = []
    for (const node of nodes) {
      if (remaining <= 0) break
      remaining -= 1
      const children = (node as { nodes?: LowcodeComponentNode[] }).nodes
      const next = children !== undefined
        ? { ...node, nodes: prune(children, depth + 1) }
        : node
      kept.push(next)
    }
    return kept
  }
  return {
    ...schema,
    regions: (schema.regions ?? []).map((region) => ({
      ...region,
      nodes: prune(region.nodes ?? [], 1),
    })),
  }
}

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

  /** 解析出的主题表；「跟随小程序皮肤」为 undefined（壳不写任何 `--feige-*` 覆盖）。 */
  const theme = computed<LowcodeThemeTokens | undefined>(() => resolveThemeTokens(deps.themeRef ?? page.value?.themeRef))

  /** 页面级表单字段收集：form-input/address-picker 输入实时写入，form-submit 动作读取并预填原生页。 */
  const formValues = ref<Record<string, string>>({})
  /** 表单驱动的数据源防抖（搜索框连续输入只取最后一次，不每次按键都发请求）。 */
  const FORM_DATA_RELOAD_MS = 300
  let formReloadTimer: ReturnType<typeof setTimeout> | null = null

  /** 当前页面里由表单值提供上下文参数的数据源 key（只有这些字段变化才需要重新取数）。 */
  function formContextKeys(schema: LowcodePageSchemaV3): Set<string> {
    const keys = new Set<string>()
    for (const binding of schema.dataBindings ?? []) {
      const registration = findDataSource(String(binding.sourceId))
      for (const contextParam of registration?.contextParams ?? []) {
        if (contextParam.source === 'form') keys.add(contextParam.key)
      }
    }
    return keys
  }

  function setFormField(key: string, value: string): void {
    if (!key) return
    formValues.value = { ...formValues.value, [key]: value }
    // 搜索类数据源跟随输入重取；普通表单（跑腿地址/费用等）没有 source=form 的绑定，不会触发。
    const current = page.value
    if (!current || !formContextKeys(current).has(key)) return
    if (formReloadTimer !== null) clearTimeout(formReloadTimer)
    formReloadTimer = setTimeout(() => {
      formReloadTimer = null
      if (page.value) void loadData(page.value)
    }, FORM_DATA_RELOAD_MS)
  }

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
   * 设置控件初值回填：switch-row / radio-group 的 props.value 被数据绑定覆盖后，
   * 同步写入 formValues。否则用户只改一个开关时，settings-save 的「全量字段」校验会缺项，
   * 整单保存失败——看起来像"保存按钮坏了"。
   *
   * 只回填这两类控件的 fieldKey；form-input 有本地输入态，强行回填会把用户正在输入的值冲掉。
   */
  const SETTINGS_CONTROL_TYPES = new Set(['switch-row', 'radio-group'])

  function hydrateSettingsFormValues(regions: BoundRegionView[]): void {
    const next = { ...formValues.value }
    let changed = false
    const walk = (nodes: BoundNodeView[]): void => {
      for (const bound of nodes) {
        const node = bound.node as LowcodeComponentNode & { props?: Record<string, unknown> }
        const componentType = String(node.componentType ?? '')
        const fieldKey = node.props?.fieldKey
        if (SETTINGS_CONTROL_TYPES.has(componentType) && typeof fieldKey === 'string' && fieldKey !== '') {
          const value = node.props?.value
          if (typeof value === 'string' || typeof value === 'boolean' || typeof value === 'number') {
            const text = String(value)
            if (next[fieldKey] !== text) {
              next[fieldKey] = text
              changed = true
            }
          }
        }
        if (node.nodes) walk(node.nodes.map((child) => ({ node: child })))
      }
    }
    walk(regions.flatMap((region) => region.nodes))
    if (changed) formValues.value = next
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
      // 详情类默认取路由参数；source=form 才读页面表单（搜索 q），
      // 不让任意表单字段混进详情数据源。
      const value = contextParam.source === 'form'
        ? formValues.value[contextParam.key]
        : deps.routeContext?.[contextParam.key]
      if (value !== undefined) context[contextParam.key] = value
    }
    return context
  }

  /** 取数代际：搜索框连续输入会并发多次 loadData，旧请求回来不能覆盖新关键词的结果。 */
  let dataLoadSeq = 0
  /** 当前页各绑定目标已注入的 overlay（分页追加时在其上累加，不能丢掉其它字段）。 */
  let currentOverlays: OverlayMap = new Map()
  /** 首屏算出的失能降级计划；翻页只追加数据，不能把首屏已降级的交易入口又放出来。 */
  let currentDegrade: DegradePlan | undefined
  /** 各数据源当前游标与是否还有下一页（load-more 点击时据此取下一页）。 */
  const dataCursors = new Map<string, { cursor: string | null; hasMore: boolean }>()

  /** 找出绑定了该数据源的 load-more 节点（含布局容器里的子节点）。 */
  function loadMoreNodeIds(schema: LowcodePageSchemaV3, sourceId: string): string[] {
    const ids: string[] = []
    const walk = (nodes: readonly LowcodeComponentNode[]): void => {
      for (const node of nodes) {
        if (String(node.componentType) === 'load-more' && String((node.props as Record<string, unknown> | undefined)?.sourceId ?? '') === sourceId) {
          ids.push(String(node.id))
        }
        if (Array.isArray(node.nodes)) walk(node.nodes as readonly LowcodeComponentNode[])
      }
    }
    for (const region of schema.regions ?? []) walk(region.nodes as readonly LowcodeComponentNode[])
    return ids
  }

  /** 把“还有没有下一页”写回 load-more 的 state，末尾显示“没有更多了”而不是一直“加载更多”。 */
  function applyLoadMoreStates(schema: LowcodePageSchemaV3, overlays: Map<string, Record<string, unknown>>): void {
    for (const [sourceId, cursorState] of dataCursors) {
      const hasItems = (schema.dataBindings ?? [])
        .filter((binding) => String(binding.sourceId) === sourceId)
        .some((binding) => {
          const items = overlays.get(String(binding.targetNodeId))?.items
          return Array.isArray(items) && items.length > 0
        })
      for (const nodeId of loadMoreNodeIds(schema, sourceId)) {
        overlays.set(nodeId, {
          ...(overlays.get(nodeId) ?? {}),
          state: cursorState.hasMore ? 'idle' : 'exhausted',
          // 空结果时不显示“加载更多/没有更多了”：列表已经写明空态，再加一行只会像故障。
          hidden: !hasItems,
        })
      }
    }
  }

  async function loadData(schema: LowcodePageSchemaV3): Promise<void> {
    const seq = ++dataLoadSeq
    currentOverlays = new Map()
    currentDegrade = undefined
    dataCursors.clear()
    if ((schema.dataBindings ?? []).length === 0) {
      dataErrors.value = []
      regions.value = buildRegions(schema, new Map())
      hydrateSettingsFormValues(regions.value)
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
        dataCursors.set(sourceId, { cursor: result.nextCursor, hasMore: result.hasMore })
      } catch (error) {
        failedSourceIds.add(sourceId)
        // 取数失败也要登记一个“无下一页”游标：否则空列表下面会挂着“加载更多”，
        // 点下去什么也不发生，看起来像按钮坏了。
        dataCursors.set(sourceId, { cursor: null, hasMore: false })
        // 领域错误（LowcodeDataSourceError）携带稳定错误码：带码前缀便于诊断与测试定位
        const code = (error as { code?: string }).code
        const message = (error as Error).message
        errors.push(`${sourceId}: ${code ? `[${code}] ` : ''}${message}`)
      }
    }))
    if (seq !== dataLoadSeq) return
    loadingData.value = false
    dataErrors.value = errors
    currentOverlays = overlays
    applyLoadMoreStates(schema, overlays)
    currentDegrade = buildDegradePlan(schema, boundSourceIds, failedSourceIds)
    regions.value = buildRegions(schema, overlays, currentDegrade)
    hydrateSettingsFormValues(regions.value)
  }

  /**
   * 加载下一页：load-more 节点带 sourceId，点到时把对应绑定的游标再取一页，
   * 追加到目标节点的 items 上（不是替换）。没有更多/无绑定/取数中直接忽略。
   */
  async function loadMore(sourceId: string): Promise<void> {
    const schema = page.value
    const cursorState = dataCursors.get(sourceId)
    if (!schema || !cursorState || !cursorState.hasMore || loadingData.value) return
    const bindings = (schema.dataBindings ?? []).filter((binding) => String(binding.sourceId) === sourceId)
    if (bindings.length === 0) return
    loadingData.value = true
    try {
      const result = await fetcher.fetch(sourceId, {
        cursor: cursorState.cursor ?? undefined,
        context: pickContext(sourceId),
      })
      const overlays = new Map(currentOverlays)
      for (const binding of bindings) {
        const targetNodeId = String(binding.targetNodeId)
        const existing = overlays.get(targetNodeId) ?? {}
        const currentItems = Array.isArray(existing.items) ? existing.items as Record<string, unknown>[] : []
        overlays.set(targetNodeId, { ...existing, items: [...currentItems, ...result.items] })
      }
      currentOverlays = overlays
      dataCursors.set(sourceId, { cursor: result.nextCursor, hasMore: result.hasMore })
      applyLoadMoreStates(schema, overlays)
      regions.value = buildRegions(schema, overlays, currentDegrade)
    } catch (error) {
      const code = (error as { code?: string }).code
      const message = (error as Error).message
      dataErrors.value = [...dataErrors.value, `${sourceId}: ${code ? `[${code}] ` : ''}${message}`]
    } finally {
      loadingData.value = false
    }
  }

  async function refresh(): Promise<void> {
    if (formReloadTimer !== null) {
      clearTimeout(formReloadTimer)
      formReloadTimer = null
    }
    const result = await store.fetch(pageKey)
    status.value = result.status
    releaseId.value = result.releaseId
    renderIssues.value = result.issues.map((issue) => `[${issue.code}] ${issue.message}`)
    if (result.error !== undefined && result.status !== 'loaded') {
      renderIssues.value.unshift(result.error)
    }
    page.value = result.page
    const platformWithForm: ActionPlatform = {
      ...deps.platform,
      getFormValues: () => formValues.value,
    }
    runner = result.page ? createActionRunner(result.page, platformWithForm) : null
    if (result.page) {
      // 渲染前健康检查：超限 schema（校验被绕过/脏数据/被篡改）截断渲染，不拖垮页面
      const shape = scanRenderShape(result.page)
      if (shape.count > LOWCODE_RENDER_LIMITS.MAX_RENDER_NODES || shape.depth > LOWCODE_RENDER_LIMITS.MAX_RENDER_DEPTH) {
        deps.platform.track('lowcode.render.over-limit', { pageKey, count: String(shape.count), depth: String(shape.depth) })
        renderIssues.value.push(`[RENDER_OVER_LIMIT] 页面节点 ${shape.count} 个/深度 ${shape.depth} 层超出渲染上限（${LOWCODE_RENDER_LIMITS.MAX_RENDER_NODES}/${LOWCODE_RENDER_LIMITS.MAX_RENDER_DEPTH}），已截断渲染`)
        await loadData(truncateSchemaForRender(result.page, LOWCODE_RENDER_LIMITS))
      } else {
        await loadData(result.page)
      }
    } else {
      regions.value = []
      dataErrors.value = []
    }
  }

  /**
   * 动作执行：item 只来自数据列表行的现场点击（可信取数结果），routeContext 只来自
   * 页面路由参数；两者都不接受宿主以外传入的任意对象，解析后仍走同一套参数白名单。
   *
   * 异步动作（settings-save）返回 pending promise：这里把 actionId 标记为进行中，
   * 渲染层据此显示 loading/aria-busy；promise settle 后必复位。计数用 Map 而不是 Set，
   * 避免同一动作并发两次时先结束的那次把另一次的 loading 提前清掉。
   */
  const pendingActionIds = ref<ReadonlySet<string>>(new Set())
  const pendingActionCounts = new Map<string, number>()

  function setActionPending(actionId: string, delta: 1 | -1): void {
    const next = Math.max(0, (pendingActionCounts.get(actionId) ?? 0) + delta)
    if (next === 0) pendingActionCounts.delete(actionId)
    else pendingActionCounts.set(actionId, next)
    pendingActionIds.value = new Set(pendingActionCounts.keys())
  }

  function runAction(actionId: string, item?: Record<string, unknown>): ActionResult | null {
    const result = runner?.run(actionId, { item, routeContext: deps.routeContext }) ?? null
    if (result?.pending) {
      setActionPending(actionId, 1)
      void result.pending.finally(() => setActionPending(actionId, -1))
    }
    return result
  }

  function reportRenderIssue(issue: { kind: string; message: string }): void {
    renderIssues.value.push(`[${issue.kind}] ${issue.message}`)
    try {
      deps.onRenderIssue?.(issue, { pageKey, releaseId: releaseId.value })
    } catch {
      // 上报链路不能反过来打断渲染；issue 已在本地数组可见。
    }
  }

  return {
    status, releaseId, page, theme, regions, dataErrors, renderIssues, loadingData,
    formValues, setFormField, pendingActionIds,
    refresh, loadMore, runAction, reportRenderIssue,
  }
}
