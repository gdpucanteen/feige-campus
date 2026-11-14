import { describe, expect, it } from 'vitest'
import zhCN from '../../../../../packages/i18n/src/locales/zh-CN/mini.json'
import zhTW from '../../../../../packages/i18n/src/locales/zh-TW/mini.json'
import enUS from '../../../../../packages/i18n/src/locales/en-US/mini.json'
import jaJP from '../../../../../packages/i18n/src/locales/ja-JP/mini.json'
import {
  RIDER_STATE_KEYS,
  RIDER_VEHICLE_KEYS,
  RIDER_DOCUMENT_KEYS,
  riderLabelOf,
} from './rider-onboarding'
import {
  SECONDHAND_ORDER_STATE_KEYS,
  SECONDHAND_LISTING_STATE_KEYS,
  SECONDHAND_DELIVERY_KEYS,
  secondhandLabelOf,
} from './secondhand-order'
import {
  ERRAND_ORDER_STATE_KEYS,
  ERRAND_ORDER_SERVICE_KEYS,
  ERRAND_ORDER_ITEM_KEYS,
  ERRAND_ORDER_SOURCE_KEYS,
  errandLabelOf,
} from './errand-order'

type Json = Record<string, unknown>

/** mini.json 顶层是 `{ "mini": { ... } }`，取内层再按点路径查键。 */
function miniRoot(raw: unknown): Json {
  const root = raw as Json
  return (root.mini ?? root) as Json
}

const LOCALES = {
  'zh-CN': miniRoot(zhCN),
  'zh-TW': miniRoot(zhTW),
  'en-US': miniRoot(enUS),
  'ja-JP': miniRoot(jaJP),
} as const

/** 共享表里存的是完整键（`mini.enums.data.*`），按点路径在 mini.json 里取值。 */
function readKey(locale: Json, key: string): unknown {
  return key
    .replace(/^mini\./, '')
    .split('.')
    .reduce<unknown>((node, part) => {
      if (typeof node !== 'object' || node === null) return undefined
      return (node as Json)[part]
    }, locale)
}

function expectAllKeysExist(table: Readonly<Record<string, string>>): void {
  for (const [code, key] of Object.entries(table)) {
    expect(key.startsWith('mini.'), `${code} 的键必须以 mini. 开头：${key}`).toBe(true)
    for (const [locale, messages] of Object.entries(LOCALES)) {
      const text = readKey(messages as Json, key)
      expect(typeof text, `${locale} 缺少 ${key}（${code}）`).toBe('string')
      expect((text as string).length, `${locale} 的 ${key} 为空`).toBeGreaterThan(0)
    }
  }
}

describe('共享展示词表与四语言文案一致', () => {
  it('骑手入驻：状态 5 / 车辆 4 / 材料 4，所有键在四语言中都存在', () => {
    expect(Object.keys(RIDER_STATE_KEYS)).toHaveLength(5)
    expect(Object.keys(RIDER_VEHICLE_KEYS)).toHaveLength(4)
    expect(Object.keys(RIDER_DOCUMENT_KEYS)).toHaveLength(4)
    expectAllKeysExist(RIDER_STATE_KEYS)
    expectAllKeysExist(RIDER_VEHICLE_KEYS)
    expectAllKeysExist(RIDER_DOCUMENT_KEYS)
  })

  it('二手订单：订单状态 9 / 商品状态 7 / 交付方式 4，所有键在四语言中都存在', () => {
    expect(Object.keys(SECONDHAND_ORDER_STATE_KEYS)).toHaveLength(9)
    expect(Object.keys(SECONDHAND_LISTING_STATE_KEYS)).toHaveLength(7)
    expect(Object.keys(SECONDHAND_DELIVERY_KEYS)).toHaveLength(4)
    expectAllKeysExist(SECONDHAND_ORDER_STATE_KEYS)
    expectAllKeysExist(SECONDHAND_LISTING_STATE_KEYS)
    expectAllKeysExist(SECONDHAND_DELIVERY_KEYS)
  })

  it('跑腿订单：状态 11 / 服务 5 / 物品 9 / 来源 1，所有键在四语言中都存在', () => {
    expect(Object.keys(ERRAND_ORDER_STATE_KEYS)).toHaveLength(11)
    expect(Object.keys(ERRAND_ORDER_SERVICE_KEYS)).toHaveLength(5)
    expect(Object.keys(ERRAND_ORDER_ITEM_KEYS)).toHaveLength(9)
    expect(Object.keys(ERRAND_ORDER_SOURCE_KEYS)).toHaveLength(1)
    expectAllKeysExist(ERRAND_ORDER_STATE_KEYS)
    expectAllKeysExist(ERRAND_ORDER_SERVICE_KEYS)
    expectAllKeysExist(ERRAND_ORDER_ITEM_KEYS)
    expectAllKeysExist(ERRAND_ORDER_SOURCE_KEYS)
  })

  it('已知码走翻译；未知码按各自契约处理，不猜中文', () => {
    const t = (key: string): string => `T(${key})`

    expect(riderLabelOf(RIDER_STATE_KEYS, 'ACTIVE', t)).toBe(
      'T(mini.enums.data.accepting-orders)',
    )
    expect(riderLabelOf(RIDER_STATE_KEYS, 'NOT_A_STATE', t)).toBe('')

    expect(secondhandLabelOf(SECONDHAND_ORDER_STATE_KEYS, 'CLOSED', t)).toBe(
      'T(mini.enums.data.closed-2)',
    )
    expect(secondhandLabelOf(SECONDHAND_ORDER_STATE_KEYS, 'NOT_A_STATE', t)).toBe('')

    expect(errandLabelOf(ERRAND_ORDER_STATE_KEYS, 'UNPAID', t)).toBe(
      'T(mini.enums.data.awaiting-payment)',
    )
    expect(errandLabelOf(ERRAND_ORDER_STATE_KEYS, 'NOT_A_STATE', t)).toBe('NOT_A_STATE')
    expect(errandLabelOf(ERRAND_ORDER_STATE_KEYS, null, t)).toBe('')
  })

  it('同一枚举在两个页面词表中不会出现两个不同键', () => {
    const collisions = Object.keys(RIDER_STATE_KEYS).filter(
      (code) => code in SECONDHAND_ORDER_STATE_KEYS || code in ERRAND_ORDER_STATE_KEYS,
    )
    expect(collisions).toEqual([])
  })
})
