/**
 * 数据绑定 overlay 注入（**任意深度**）。
 *
 * 契约对绑定目标的要求是"必须是本页存在的节点 id"（`docs/lowcode-platform-schema-v3.md` §4）——
 * 是**存在性**，不含"必须在区域顶层"。3.1 起容器可携带 `nodes` 子节点，而上一版实现只按
 * `region.nodes` 顶层 map overlay ⇒ 容器内被绑定的节点渲染时拿不到数据：既不报错也不显示内容
 * （静默失效）。同一判据在契约侧也做过一次同源修复（`page-schema-v3.ts` 的 `collectNodeIds`）。
 *
 * 三条语义与顶层实现逐条对齐（勿改）：
 * 1. **无 overlay 不判 visibleWhen**：fail-open——数据未达（加载中/绑定失败/未绑定）不放大成内容缺失；
 * 2. 有 overlay 则合并 props 后判 visibleWhen，不成立即**连同子树**一起剔除；
 * 3. 无变化时**返回原对象/原数组元素**（保留引用身份：编辑器 shell 的 diff 与 `v-for` key 依赖它）。
 */
import type { components } from '@api-schema'
import type { LowcodeVisibleWhenCondition } from '../../../../../../packages/api-contract/src/lowcode/visible-when'
import { isConditionMet } from '../../../../../../packages/api-contract/src/lowcode/visible-when'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

/** 目标节点 id → 要合并进 props 的字段（同一目标的多条绑定已按 overlay 聚合）。 */
export type OverlayMap = ReadonlyMap<string, Record<string, unknown>>

/** 单个节点：合并 overlay + 递归子树。返回 null = 被 visibleWhen 判定剔除（连同其子树）。 */
export function applyOverlayToNode(
  node: LowcodeComponentNode,
  overlays: OverlayMap,
): LowcodeComponentNode | null {
  const overlay = overlays.get(String(node.id))
  const baseProps = (node.props && typeof node.props === 'object' ? node.props : {}) as Record<string, unknown>
  const merged = overlay ? { ...node, props: { ...baseProps, ...overlay } } : node
  if (overlay) {
    const condition = merged.visibleWhen as LowcodeVisibleWhenCondition | null | undefined
    if (condition && !isConditionMet(condition, merged.props as Record<string, unknown>)) return null
  }
  const children = merged.nodes
  if (!Array.isArray(children)) return merged
  const applied = applyOverlaysToNodes(children, overlays)
  // 子树无变化 ⇒ 保留原引用（同语义 3）
  if (applied.length === children.length && applied.every((child, i) => child === children[i])) return merged
  return { ...merged, nodes: applied }
}

/** 数组版：剔除被 visibleWhen 判掉的节点（等价于原顶层实现的 `.filter(entry => entry !== null)`）。 */
export function applyOverlaysToNodes(
  nodes: readonly LowcodeComponentNode[],
  overlays: OverlayMap,
): LowcodeComponentNode[] {
  const out: LowcodeComponentNode[] = []
  for (const node of nodes) {
    const applied = applyOverlayToNode(node, overlays)
    if (applied !== null) out.push(applied)
  }
  return out
}
