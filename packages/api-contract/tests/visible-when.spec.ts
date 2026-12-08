/**
 * visibleWhen 条件显隐求值契约测试（与 LowcodeCondition 语义对齐）。
 * 双端共享纯函数：mini/H5 渲染端与编辑器入口共用的同一份判定。
 */
import { describe, expect, it } from 'vitest'
import { isConditionMet } from '../src/lowcode/visible-when'

describe('isConditionMet', () => {
  const context = {
    state: 'PUBLISHED',
    count: 0,
    flag: false,
    empty: '',
    nested: { items: ['a'], meta: { locked: true } },
  }

  it('eq：严格相等（0/false/空串不与 undefined 混淆）', () => {
    expect(isConditionMet({ fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' }, context)).toBe(true)
    expect(isConditionMet({ fieldPath: 'state', operator: 'eq', value: 'DRAFT' }, context)).toBe(false)
    expect(isConditionMet({ fieldPath: 'count', operator: 'eq', value: 0 }, context)).toBe(true)
    expect(isConditionMet({ fieldPath: 'flag', operator: 'eq', value: false }, context)).toBe(true)
    expect(isConditionMet({ fieldPath: 'empty', operator: 'eq', value: '' }, context)).toBe(true)
    // 字段缺失：eq 不成立（与 ne 缺失恒真互反，见下一条）
    expect(isConditionMet({ fieldPath: 'ghost', operator: 'eq', value: 'x' }, context)).toBe(false)
  })

  it('ne：字段缺失时恒真（缺席视为"不等于任何值"）', () => {
    expect(isConditionMet({ fieldPath: 'state', operator: 'ne', value: 'DRAFT' }, context)).toBe(true)
    expect(isConditionMet({ fieldPath: 'state', operator: 'ne', value: 'PUBLISHED' }, context)).toBe(false)
    expect(isConditionMet({ fieldPath: 'ghost', operator: 'ne', value: 'x' }, context)).toBe(true)
  })

  it('exists / not_exists：缺席语义互反', () => {
    expect(isConditionMet({ fieldPath: 'state', operator: 'exists' }, context)).toBe(true)
    expect(isConditionMet({ fieldPath: 'ghost', operator: 'exists' }, context)).toBe(false)
    expect(isConditionMet({ fieldPath: 'ghost', operator: 'not_exists' }, context)).toBe(true)
    // 嵌套路径
    expect(isConditionMet({ fieldPath: 'nested.meta.locked', operator: 'exists' }, context)).toBe(true)
    expect(isConditionMet({ fieldPath: 'nested.meta.missing', operator: 'not_exists' }, context)).toBe(true)
    // 中段缺失：整条路径视为缺席
    expect(isConditionMet({ fieldPath: 'ghost.deeper', operator: 'exists' }, context)).toBe(false)
  })

  it('未知 operator 保守判不成立（schema 校验器在上游拦截，这里是最后一道）', () => {
    expect(isConditionMet({ fieldPath: 'state', operator: 'bogus' as never, value: 'x' }, context)).toBe(false)
  })
})
