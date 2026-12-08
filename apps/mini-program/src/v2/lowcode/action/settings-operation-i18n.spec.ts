/**
 * 设置写回注册表（contract）中文的本地化护栏。
 *
 * `settings-operations.ts` 的 `field.label` / `successMessage` 是契约数据（发布校验、运行时共用），
 * 不能为语言分叉；但它们在运行时**会直接上屏**（拒绝提示里的字段名、保存成功 toast）。
 * 所以执行器按 `operationKey` / `formKey` 取译文、键缺失才回退原文 —— 本 spec 守的就是
 * "注册表新增 operation/field 时，四语词典必须同时跟上"，否则 en/ja/tw 用户会看到中文。
 */
import { describe, expect, it } from 'vitest'
import { MINI_MESSAGES, MINI_LOCALES } from '../../i18n'
import { LOWCODE_SETTINGS_OPERATIONS } from '../../../../../../packages/api-contract/src/lowcode/settings-operations'

function lookup(locale: string, dotted: string): unknown {
  const tree = MINI_MESSAGES[locale as keyof typeof MINI_MESSAGES] as Record<string, unknown> | undefined
  if (!tree) return undefined
  let cursor: unknown = tree
  for (const part of dotted.split('.')) {
    if (cursor === null || typeof cursor !== 'object') return undefined
    cursor = (cursor as Record<string, unknown>)[part]
  }
  return cursor
}

describe('设置写回注册表文案四语齐备', () => {
  it('每个 operation 的成功提示在四种语言里都有译文', () => {
    for (const operation of LOWCODE_SETTINGS_OPERATIONS) {
      for (const locale of MINI_LOCALES) {
        const text = lookup(locale, `lowcode.action.settingsSaved.${operation.operationKey}`)
        expect(typeof text, `${locale} settingsSaved.${operation.operationKey}`).toBe('string')
        expect((text as string).length).toBeGreaterThan(0)
      }
    }
  })

  it('每个字段名在四种语言里都有译文', () => {
    for (const operation of LOWCODE_SETTINGS_OPERATIONS) {
      for (const field of operation.fields) {
        for (const locale of MINI_LOCALES) {
          const text = lookup(locale, `lowcode.action.settingsFields.${operation.operationKey}.${field.formKey}`)
          expect(typeof text, `${locale} settingsFields.${operation.operationKey}.${field.formKey}`).toBe('string')
        }
      }
    }
  })

  it('zh-CN 译文与注册表原文逐字一致（改了契约文案而没改词典，这条会红）', () => {
    for (const operation of LOWCODE_SETTINGS_OPERATIONS) {
      expect(lookup('zh-CN', `lowcode.action.settingsSaved.${operation.operationKey}`)).toBe(operation.successMessage)
      for (const field of operation.fields) {
        expect(lookup('zh-CN', `lowcode.action.settingsFields.${operation.operationKey}.${field.formKey}`)).toBe(field.label)
      }
    }
  })
})
