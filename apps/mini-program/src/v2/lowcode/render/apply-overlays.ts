/**
 * 数据绑定 overlay 注入（**任意深度**）。
 *
 * 契约对绑定目标的要求是"必须是本页存在的节点 id"（`docs/lowcode-platform-schema-v3.md` §4）——
 * 是**存在性**，不含"必须在区域顶层"。3.1 起容器可携带 `nodes` 子节点，而上一版实现只按
 * `region.nodes` 顶层 map overlay ⇒ 容器内被绑定的节点渲染时拿不到数据：既不报错也不显示内容
 * （静默失效）。同一判据在契约侧也做过一次同源修复（`page-schema-v3.ts` 的 `collectNodeIds`）。
 *
 * 三条语义与顶层实现逐条对齐（勿改）：
 * 1. **无 overlay 默认不判 visibleWhen**：fail-open——数据未达（加载中/绑定失败/未绑定）不放大成内容缺失；
 *    唯一例外是节点显式声明 `visibleWhen.onMissing: 'hide'`：能力门等入口取不到能力位就不渲染（fail-closed）。
 * 2. 有 overlay 则合并 props 后判 visibleWhen，不成立即**连同子树**一起剔除；
 * 3. 无变化时**返回原对象/原数组元素**（保留引用身份：编辑器 shell 的 diff 与 `v-for` key 依赖它）。
 * 4. **交易关键组件不参与 visibleWhen 剔除**：条件不成立也保留，入口必须始终可见（后端兜底兜不住的存量脏文档）。
 * 5. **身份来源取数失败 → 整体降级为 error-state**：交易入口与其绑定目标不再放"模板占位 + 武装按钮"，
 *    而是红字不可用态（见 {@link DegradePlan}，判据源是契约 TRANSACTION_ENTRY_IDENTITY_SOURCES）。
 */
import type { components } from '@api-schema'
import type { LowcodeVisibleWhenCondition } from '../../../../../../packages/api-contract/src/lowcode/visible-when'
import { isConditionMet } from '../../../../../../packages/api-contract/src/lowcode/visible-when'
import { TRANSACTION_CRITICAL_COMPONENT_TYPES } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

/**
 * 交易关键组件不得被条件剔除（与服务端 LowcodeSchemaPrecheck / 契约校验同口径的运行时兜底）。
 * 合法发布链路已在契约与服务端双侧拦截，这里是给存量脏文档与绕过预检的交付通道兜底：
 * 报名/购买/登录/订单状态入口一旦被隐藏，就是「页面在、入口没了」的静默业务损失。
 */
const TRANSACTION_CRITICAL = new Set<string>(TRANSACTION_CRITICAL_COMPONENT_TYPES)
const ITEM_SCOPE_PREFIX = '$item.'
/** 条目作用域条件在 overlay 阶段无法求值（`$item` 尚未注入），交给循环条目作用域处理。 */
function isItemScopedCondition(condition: unknown): boolean {
  return !!condition && typeof condition === 'object'
    && String((condition as { fieldPath?: unknown }).fieldPath ?? '').startsWith(ITEM_SCOPE_PREFIX)
}

/** 目标节点 id → 要合并进 props 的字段（同一目标的多条绑定已按 overlay 聚合）。 */
export type OverlayMap = ReadonlyMap<string, Record<string, unknown>>

/**
 * 失能降级计划（CT-B2）。
 *
 * 判据源是契约的 {@link TRANSACTION_ENTRY_IDENTITY_SOURCES}：入口「报的是哪个活动/哪件商品」
 * 由身份来源决定。取数失败时若入口仍然武装，用户点下去看似发起报名/购买，身份却根本没取到；
 * 同页主体展示位还在放模板占位（写死的倒计时时间戳、「商品标题（点击编辑）」）。
 *
 * 为什么策略不落在这里：要不要降级需要 `dataBindings`（哪些来源失败、绑到哪个节点），
 * 本模块只拿得到 overlay。故由 use-lowcode-page 算好名单传入，此处只负责按名单降级。
 */
export interface DegradePlan {
  /** 身份来源取数失败的交易入口组件类型：入口整体降级，不再武装。 */
  entryTypes: ReadonlySet<string>
  /** 身份来源取数失败的绑定目标节点 id：不再放模板占位。 */
  targetNodeIds: ReadonlySet<string>
}

import { t } from '../../i18n'

const DEGRADED_TITLE = () => t('mini.misc.degradedTitle')

/**
 * 降级为**已登记且已实现**的 error-state 组件：红字错误块、无 events（点不动）、无子节点。
 * 复用登记组件而非自造形状——否则 propsSchema 校验会把它打成 invalid-props，
 * 报出来的是「组件配置不合法」而不是事实（取数失败）。
 */
function degradeNode(node: LowcodeComponentNode): LowcodeComponentNode {
  const { nodes: _droppedChildren, ...rest } = node
  return {
    ...rest,
    componentType: 'error-state',
    componentVersion: '1.0.0',
    props: { title: DEGRADED_TITLE() },
    style: {},
    events: [],
    visibleWhen: null,
  }
}

/** 单个节点：合并 overlay + 递归子树。返回 null = 被 visibleWhen 判定剔除（连同其子树）。 */
export function applyOverlayToNode(
  node: LowcodeComponentNode,
  overlays: OverlayMap,
  degrade?: DegradePlan,
): LowcodeComponentNode | null {
  // 降级优先于 overlay/visibleWhen：身份来源都失败了，合并与条件判定都没有意义
  if (degrade !== undefined
    && (degrade.entryTypes.has(String(node.componentType)) || degrade.targetNodeIds.has(String(node.id)))) {
    return degradeNode(node)
  }
  const overlay = overlays.get(String(node.id))
  const baseProps = (node.props && typeof node.props === 'object' ? node.props : {}) as Record<string, unknown>
  const merged = overlay ? { ...node, props: { ...baseProps, ...overlay } } : node
  if (overlay !== undefined) {
    const condition = merged.visibleWhen as LowcodeVisibleWhenCondition | null | undefined
    if (condition && !isItemScopedCondition(condition) && !TRANSACTION_CRITICAL.has(String(merged.componentType))
      && !isConditionMet(condition, merged.props as Record<string, unknown>)) return null
  } else {
    // 能力门 opt-in：取数失败/尚未返回 ⇒ 直接不渲染，和原生“能力未开就隐藏入口”同口径。
    // 未声明 onMissing 的节点保持既有 fail-open，不把普通数据故障放大成内容缺失。
    const condition = node.visibleWhen as LowcodeVisibleWhenCondition | null | undefined
    if (condition?.onMissing === 'hide' && !isItemScopedCondition(condition)
      && !TRANSACTION_CRITICAL.has(String(node.componentType))) return null
  }
  const children = merged.nodes
  if (!Array.isArray(children)) return merged
  const applied = applyOverlaysToNodes(children, overlays, degrade)
  // 子树无变化 ⇒ 保留原引用（同语义 3）
  if (applied.length === children.length && applied.every((child, i) => child === children[i])) return merged
  return { ...merged, nodes: applied }
}

/** 数组版：剔除被 visibleWhen 判掉的节点（等价于原顶层实现的 `.filter(entry => entry !== null)`）。 */
export function applyOverlaysToNodes(
  nodes: readonly LowcodeComponentNode[],
  overlays: OverlayMap,
  degrade?: DegradePlan,
): LowcodeComponentNode[] {
  const out: LowcodeComponentNode[] = []
  for (const node of nodes) {
    const applied = applyOverlayToNode(node, overlays, degrade)
    if (applied !== null) out.push(applied)
  }
  return out
}
