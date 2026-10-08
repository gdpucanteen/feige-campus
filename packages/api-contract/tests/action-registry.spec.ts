/**
 * 动作注册表 ↔ Page Schema 校验器同步测试。
 * 编辑器表单（action-registry）与权威约束（page-schema-v3 ACTION_TYPES/ACTION_RULES）
 * 不得分叉：类型集合、必填集、允许字段集逐一钉住。
 */
import { describe, expect, it } from 'vitest'
import {
  LOWCODE_ACTION_TYPES,
  registryRuleOf,
  resolveActionType,
} from '../src/lowcode/action-registry'
import { ACTION_RULES, ACTION_TYPES } from '../src/lowcode/page-schema-v3'

describe('action-registry × page-schema-v3 同步', () => {
  it('动作类型集合与校验器白名单完全一致', () => {
    expect(LOWCODE_ACTION_TYPES.map((m) => m.actionType).sort()).toEqual([...ACTION_TYPES].sort())
  })

  it.each(LOWCODE_ACTION_TYPES.map((m) => [m.actionType, m] as const))(
    '%s：必填集与允许字段集和校验器规则一致',
    (_, manifest) => {
      const rule = ACTION_RULES[manifest.actionType]
      expect(rule).toBeDefined()
      const derived = registryRuleOf(manifest)
      expect(derived.required).toEqual(rule.required)
      expect([...derived.allowed].sort()).toEqual([...rule.allowed].sort())
    },
  )

  it('每个 defaultConfig 覆盖无条件必填字段，且不含白名单外的键', () => {
    for (const manifest of LOWCODE_ACTION_TYPES) {
      for (const field of manifest.fields.filter((f) => f.required && !f.showForTargets)) {
        expect(manifest.defaultConfig[field.key], `${manifest.actionType}.${field.key} 缺默认值`).toBeDefined()
      }
      const allowedKeys = new Set([...manifest.fields.map((f) => f.key)])
      for (const key of Object.keys(manifest.defaultConfig)) {
        expect(allowedKeys.has(key), `${manifest.actionType}.defaultConfig 携带白名单外字段 ${key}`).toBe(true)
      }
    }
  })

  it('navigate 的条件字段按 target 联动且覆盖全部四档', () => {
    const navigate = resolveActionType('navigate')
    if (navigate.status !== 'ok') throw new Error('navigate 未登记')
    const conditional = navigate.manifest.fields.filter((f) => f.showForTargets)
    expect(conditional.map((f) => f.key).sort()).toEqual(['externalUrl', 'pageKey', 'route'].sort())
    const covered = new Set(conditional.flatMap((f) => f.showForTargets ?? []))
    const targetField = navigate.manifest.fields.find((f) => f.key === 'target')
    for (const target of targetField?.enumValues ?? []) {
      expect(covered.has(target), `target ${target} 无对应条件字段`).toBe(true)
    }
  })

  it('未知动作类型显式拒绝', () => {
    expect(resolveActionType('ghost-action').status).toBe('unknown')
  })
})
