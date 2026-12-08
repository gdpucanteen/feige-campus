/**
 * 循环容器的条目作用域（Phase 1 最小实现）。
 *
 * 约定：子节点 props 里以 `$item.` 开头的字符串，按当前条目的点号路径取值。
 * - 只支持数据字段读取，不执行 JS、不拼表达式、不允许原型链路径；
 * - 取不到时按 propsSchema 回退到该类型的一个合法空值（文本用空格、数字 0、
 *   布尔 false、枚举取第一项），避免缺字段直接把组件打成 invalid-props；
 * - 递归处理子树；嵌套 repeat-container 只解析它自己的 items，子模板留给内层。
 */
import type { components } from '@api-schema'
import { isConditionMet, type LowcodeVisibleWhenCondition } from '../../../../../../packages/api-contract/src/lowcode/visible-when'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

const ITEM_PREFIX = '$item.'

type PropSchemaLookup = (node: LowcodeComponentNode) => Record<string, unknown> | undefined

function readItemPath(item: Record<string, unknown>, path: string): unknown {
  let current: unknown = item
  for (const segment of path.split('.')) {
    if (segment === '__proto__' || segment === 'constructor' || segment === 'prototype') return undefined
    if (current === null || typeof current !== 'object') return undefined
    current = (current as Record<string, unknown>)[segment]
  }
  return current
}

/** 缺字段时按 schema 兜一个“类型合法但视觉为空”的值，而不是让校验器报配置不合法。 */
function fallbackFor(schema: unknown): unknown {
  if (schema === null || typeof schema !== 'object') return ''
  const typed = schema as { type?: unknown; enum?: unknown[]; minLength?: unknown; minimum?: unknown }
  if (Array.isArray(typed.enum) && typed.enum.length > 0) return typed.enum[0]
  if (typed.type === 'number' || typed.type === 'integer') {
    return typeof typed.minimum === 'number' ? typed.minimum : 0
  }
  if (typed.type === 'boolean') return false
  if (typed.type === 'array') return []
  if (typed.type === 'object') return {}
  // 文本必填（minLength ≥ 1）用等长空格撑过校验，界面上仍是空行。
  return typeof typed.minLength === 'number' && typed.minLength > 0 ? ' '.repeat(Math.ceil(typed.minLength)) : ''
}

function resolveProp(value: unknown, item: Record<string, unknown>, schema: unknown): unknown {
  if (typeof value !== 'string' || !value.startsWith(ITEM_PREFIX)) return value
  const resolved = readItemPath(item, value.slice(ITEM_PREFIX.length))
  return resolved === undefined || resolved === null ? fallbackFor(schema) : resolved
}

/** `$item.` 条件在当前条目上求值；未命中就整棵子树不渲染（等价于 visibleWhen 剔除）。 */
function visibleWhenForItem(node: LowcodeComponentNode, item: Record<string, unknown>): {
  hidden: boolean
  visibleWhen: LowcodeComponentNode['visibleWhen']
} {
  const raw = node.visibleWhen
  if (raw === null || raw === undefined || typeof raw !== 'object') {
    return { hidden: false, visibleWhen: node.visibleWhen }
  }
  const condition = raw as LowcodeVisibleWhenCondition
  if (typeof condition.fieldPath !== 'string' || !condition.fieldPath.startsWith(ITEM_PREFIX)) {
    return { hidden: false, visibleWhen: node.visibleWhen }
  }
  const resolved: LowcodeVisibleWhenCondition = {
    ...condition,
    fieldPath: condition.fieldPath.slice(ITEM_PREFIX.length),
  }
  return isConditionMet(resolved, item)
    ? { hidden: false, visibleWhen: null }
    : { hidden: true, visibleWhen: node.visibleWhen }
}

/** 克隆节点并把 `$item.` props / visibleWhen 解析成当前条目；条件不命中返回 null。 */
export function scopeNodeForItem(
  node: LowcodeComponentNode,
  item: Record<string, unknown>,
  schemaLookup?: PropSchemaLookup,
): LowcodeComponentNode | null {
  const visibility = visibleWhenForItem(node, item)
  if (visibility.hidden) return null
  const propSchemas = schemaLookup?.(node) ?? {}
  const props = node.props && typeof node.props === 'object'
    ? Object.fromEntries(Object.entries(node.props as Record<string, unknown>)
      .map(([key, value]) => [key, resolveProp(value, item, propSchemas[key])]))
    : node.props
  const base = visibility.visibleWhen === null && node.visibleWhen !== null && node.visibleWhen !== undefined
    ? { ...node, visibleWhen: null }
    : node
  // 嵌套循环：只把它的 items 等 props 按外层条目解析；子模板留给内层循环自己解析，
  // 否则内层 `$item.` 会在外层就被吃掉成空串。
  if (node.componentType === 'repeat-container' || !Array.isArray(node.nodes)) {
    return props === base.props && base === node ? node : { ...base, props }
  }
  const children = node.nodes
    .map((child) => scopeNodeForItem(child, item, schemaLookup))
    .filter((child): child is LowcodeComponentNode => child !== null)
  return { ...base, props, nodes: children }
}
