/**
 * 设置写回操作注册表（2026-11-10）。
 * 契约侧的"受控写面"必须能独立验证：动作只能引用 operationKey，接口与字段表由本表固定。
 */
import { describe, expect, it } from 'vitest'
import {
  findSettingsOperation,
  LOWCODE_SETTINGS_OPERATION_KEYS,
  LOWCODE_SETTINGS_OPERATIONS,
} from '../src/lowcode/settings-operations'

describe('低代码设置写回操作注册表', () => {
  it('目前只登记隐私设置一条，key 冻结', () => {
    expect(LOWCODE_SETTINGS_OPERATIONS.map((operation) => operation.operationKey)).toEqual(['profile-privacy'])
    expect(LOWCODE_SETTINGS_OPERATION_KEYS).toEqual(['profile-privacy'])
  })

  it('未登记的 operationKey 返回 null（动作校验据此报 SETTINGS_OPERATION_UNKNOWN）', () => {
    expect(findSettingsOperation('profile-privacy')).not.toBeNull()
    expect(findSettingsOperation('')).toBeNull()
    expect(findSettingsOperation('anything-else')).toBeNull()
  })

  it('隐私操作固定 PUT /api/v2/profile-privacy，字段表 6 项且全部必填', () => {
    const operation = findSettingsOperation('profile-privacy')
    expect(operation?.method).toBe('PUT')
    expect(operation?.path).toBe('/api/v2/profile-privacy')
    expect(operation?.successMessage).toBe('隐私设置已保存')
    expect(operation?.fields).toHaveLength(6)
    expect(operation?.fields.every((field) => field.required)).toBe(true)
    expect(operation?.fields.filter((field) => field.type === 'boolean')).toHaveLength(5)
    expect(operation?.fields.filter((field) => field.type === 'string')).toHaveLength(1)
  })

  it('formKey / payloadKey 不重复且都是合法字段名（运行时按这两个名字取值和提交）', () => {
    const operation = findSettingsOperation('profile-privacy')
    const formKeys = operation?.fields.map((field) => field.formKey) ?? []
    const payloadKeys = operation?.fields.map((field) => field.payloadKey) ?? []
    expect(new Set(formKeys).size).toBe(formKeys.length)
    expect(new Set(payloadKeys).size).toBe(payloadKeys.length)
    for (const key of [...formKeys, ...payloadKeys]) {
      expect(key).toMatch(/^[a-zA-Z][a-zA-Z0-9_]{0,63}$/)
    }
    for (const field of operation?.fields ?? []) {
      expect(field.label.length).toBeGreaterThan(0)
    }
  })
})
