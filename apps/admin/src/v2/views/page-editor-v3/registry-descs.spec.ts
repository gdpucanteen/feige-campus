/**
 * 层 B 描述文本（propsSchema / 动作字段的 description）↔ i18n 键一致性。
 *
 * 背景：§14 本地化了注册表的 displayName / label（96 键，由 check-registry-labels 门禁
 * 正则解析守护）；但 propsSchema 的字段说明、动作字段的 description 是**嵌套结构**，
 * 正则需要跨行 + 括号配平才能归属到 (组件, 字段) —— 判据脆弱。本 spec 直接导入注册表
 * 真实数据遍历，把「键存在 + zh-CN 逐字等于注册表原文」钉成回归：
 *   - 注册表新增/修改描述 → 本 spec 红，提示同步 i18n；
 *   - i18n 侧改 zh-CN 而不改注册表 → 同样红（单一事实源）。
 * en/ja/tw 只断言键存在；「是否真译」由 check-translation-placeholders.mjs 负责。
 *
 * 覆盖范围=**编辑器真实渲染的描述**：组件属性说明（propsSchema.properties.description）、
 * 数组/对象条目子属性说明（items/properties 子级）、动作字段说明（fields.description）。
 * 数据源字段 description 不在编辑器渲染（绑定面板只列字段名），故不收——避免无消费的键。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { LOWCODE_COMPONENTS } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { LOWCODE_ACTION_TYPES } from '../../../../../../packages/api-contract/src/lowcode/action-registry'

const LANGS = ['zh-CN', 'en-US', 'ja-JP', 'zh-TW'] as const

/** JSON Schema 节点（受限子集，只取遍历需要的字段）。 */
type SchemaNode = {
  description?: string
  properties?: Record<string, SchemaNode>
  items?: SchemaNode
}

/** 从注册表收集期望映射：i18n 键（相对 admin.v2.pageEditor）→ zh-CN 基准值。 */
function collectExpected(): Map<string, string> {
  const expected = new Map<string, string>()
  const put = (key: string, value?: string) => {
    if (typeof value === 'string' && value.length > 0) expected.set(key, value)
  }
  for (const manifest of LOWCODE_COMPONENTS) {
    const props = (manifest.propsSchema as SchemaNode).properties ?? {}
    for (const [fieldKey, schema] of Object.entries(props)) {
      put(`propFieldDescs.${manifest.componentType}.${fieldKey}`, schema.description)
      // 结构化字段的子属性说明：数组走 items、对象走 properties（面板同一套行渲染）。
      // 子属性键独立类目 propItemDescs——父字段同名时（tabs.items）避免串味。
      const children = schema.items?.properties ?? schema.properties
      if (children) {
        for (const [childKey, childSchema] of Object.entries(children)) {
          put(`propItemDescs.${manifest.componentType}.${fieldKey}.${childKey}`, childSchema.description)
        }
      }
    }
  }
  for (const action of LOWCODE_ACTION_TYPES) {
    for (const field of action.fields) {
      put(`actionFieldDescs.${action.actionType}.${field.key}`, field.description)
    }
  }
  return expected
}

function loadLocales(): Record<string, Record<string, unknown>> {
  const here = path.dirname(fileURLToPath(import.meta.url))
  const locales: Record<string, Record<string, unknown>> = {}
  for (const lang of LANGS) {
    const file = path.join(here, '..', '..', '..', '..', '..', '..', 'packages', 'i18n', 'src', 'locales', lang, 'admin.json')
    const doc = JSON.parse(readFileSync(file, 'utf8'))
    locales[lang] = (doc?.admin?.v2?.pageEditor ?? {}) as Record<string, unknown>
  }
  return locales
}

const lookup = (tree: Record<string, unknown>, key: string): string | undefined => {
  let cursor: unknown = tree
  for (const part of key.split('.')) {
    if (!cursor || typeof cursor !== 'object' || !(part in cursor)) return undefined
    cursor = (cursor as Record<string, unknown>)[part]
  }
  return typeof cursor === 'string' ? cursor : undefined
}

describe('注册表层 B 描述文本 ↔ i18n 键一致性', () => {
  const expected = collectExpected()

  it('分母自检：注册表里确实存在待本地化的描述文本（遍历失效即红）', () => {
    // 2026-10-26 form-submit 字段映射面板：form-input/address-picker 的 fieldKey 属性说明 +2、
    // form-submit 动作字段说明 +2（此前注册表有 description 但 i18n 漏键，门禁据此钉死）。
    // 2026-11-09 低代码数据消费：data-list.emptyText、load-more.sourceId、user-card.disabled/disabledText +4。
    // 2026-11-10 设置写回组件：switch-row 11 个属性说明 + radio-group 12 个属性说明 + options 3 个条目说明；
    // 同时 settings-save 动作新增 operationKey 说明。合计 225 → 244。
    // 2026-11-10 边框自定义补口：switch-row / radio-group 各增加 bgColor / borderColor / borderWidth / radius 4 条，合计 244 → 252。
    // 2026-11-10 设置语义区块：settings-appearance 14 + settings-notification 13 + settings-consent 14 + settings-account 16 = 57 条属性说明。
    // 2026-11-12 并线新入册 7 个卡片/清单组件（wallet-ledger-list 18、invite-tier-list 18、
    //   errand-order-card 26、secondhand-order-card 32、rider-onboarding-card 32、
    //   help-faq-list 28、feedback-thread-list 14 = 168 条属性说明）：311 → 479，
    //   其中组件属性说明 277 → 445、条目子属性说明 24（两组不变）、动作字段说明 10（不变）。
    // 2026-11-27 基数订正：注册表 HEAD 实际是 480 / 组件属性说明 446（此前 spec 基数漏跟一条，
    //   四条断言里只有 size 与 propFieldDescs 两条红；另两条前缀不变，说明多的确实是一条组件属性说明）。
    // 2026-11-28 布局表达力补 6 条：button iconKey/block + container gap/align/justify/wrap；
    // 同日按钮二次确认再补 1 条 confirmText。
    // 2026-11-28 循环容器补 3 条 items/limit/emptyText；实跑基数：组件属性说明 456、条目子属性说明 24、动作字段说明 10（合计 490）。
    expect(expected.size).toBe(490)
    const byPrefix = (prefix: string) => [...expected.keys()].filter((k) => k.startsWith(prefix)).length
    expect(byPrefix('propFieldDescs.')).toBe(456)
    expect(byPrefix('propItemDescs.')).toBe(24)
    expect(byPrefix('actionFieldDescs.')).toBe(10)
  })

  it('每条描述在四语言都有键，且 zh-CN 逐字等于注册表原文', () => {
    const locales = loadLocales()
    const problems: string[] = []
    for (const [key, base] of expected) {
      const zh = lookup(locales['zh-CN'], key)
      if (zh === undefined) problems.push(`[zh-CN] ${key}: 缺键（注册表「${base}」）`)
      else if (zh !== base) problems.push(`[zh-CN] ${key}: i18n「${zh}」≠ 注册表「${base}」`)
      for (const lang of LANGS) {
        if (lang === 'zh-CN') continue
        if (lookup(locales[lang], key) === undefined) problems.push(`[${lang}] ${key}: 缺键`)
      }
    }
    expect(problems).toEqual([])
  })
})
