/**
 * visibleWhen 条件显隐求值（双端共享纯函数）。
 *
 * 契约语义（Page Schema v3 LowcodeCondition）：
 *  - fieldPath 对节点自身数据空间求值（数据绑定 overlay 合并进 props 后的键路径，`.` 分层）；
 *  - eq/ne 必须带 value（string/number/boolean 严格相等比较），exists/not_exists 禁止 value；
 *  - 求值上下文缺失（字段不存在）时 eq 判 false、ne 判 true（缺失即不等于 value，按 fail-open 保留显示）、
 *    exists 判 false、not_exists 判 true——
 *    除 ne/not_exists 的"缺席即真"外，eq/exists 缺失一律按条件不成立处理：
 *    数据未达（加载中/绑定失败）不隐藏内容，避免把数据故障放大成整页空白（失败可见哲学的显示面）。
 *  - 节点级 `onMissing: 'hide'` 由渲染层在"完全没有 overlay"时先行处理；本函数只负责有数据后的算子求值。
 * 本函数不做白名单校验（fieldPath 形态/operator 枚举由 Page Schema 校验器与编辑器入口负责）。
 */

export interface LowcodeVisibleWhenCondition {
  fieldPath: string
  operator: 'eq' | 'ne' | 'exists' | 'not_exists'
  /**
   * 数据绑定取数失败/尚未返回时的显隐策略。
   * 缺省 show：保持既有 fail-open（数据未达不把内容隐藏）。
   * hide：能力门等必须 fail-closed 的入口使用——取不到能力位就不显示入口。
   */
  onMissing?: 'show' | 'hide'
  value?: string | number | boolean
}

export type VisibleWhenContext = Record<string, unknown>

/** 按 `.` 分层路径取值；路径中段非对象时返回 undefined（缺失）。 */
function readPath(context: VisibleWhenContext, fieldPath: string): unknown {
  let current: unknown = context
  for (const segment of fieldPath.split('.')) {
    if (current === null || typeof current !== 'object') return undefined
    current = (current as Record<string, unknown>)[segment]
  }
  return current
}

/** 条件是否成立；上下文缺失按各算子的"缺席语义"判定（见模块注释）。 */
export function isConditionMet(condition: LowcodeVisibleWhenCondition, context: VisibleWhenContext): boolean {
  const raw = readPath(context, condition.fieldPath)
  const present = raw !== undefined
  switch (condition.operator) {
    case 'exists':
      return present
    case 'not_exists':
      return !present
    case 'eq':
      return present && raw === condition.value
    case 'ne':
      return !present || raw !== condition.value
    default:
      return false
  }
}
