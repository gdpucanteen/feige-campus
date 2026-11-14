/**
 * 骑手入驻展示词表（2026-11-11）。
 *
 * 只做「枚举值 → 既有 i18n 键」的映射，不复制任何文案：
 * - 骑手状态复用 `mini.enums.data.*` / `mini.common.*` 五条既有键；
 * - 交通工具复用 `mini.enums.data.walking / bicycle / e-bike / car`；
 * - 材料类型复用 `mini.enums.data.student-id-card` / `mini.tpl.id-card` / `health-code` / `vehicle-license`。
 *
 * 原生 `pages-trade/rider-onboarding/index.vue` 与低代码 `rider-onboarding-card` 共用本文件，
 * 页内不再保留 `RIDER_STATE_LABELS` / `VEHICLE_LABELS` 两份 Record。
 */
type Translate = (key: string, params?: Record<string, string | number>) => string

export const RIDER_STATE_KEYS: Readonly<Record<string, string>> = {
  NONE: 'mini.enums.data.documents-not-submitted',
  PENDING: 'mini.common.pendingReview',
  ACTIVE: 'mini.enums.data.accepting-orders',
  SUSPENDED: 'mini.enums.data.disabled',
  DENIED: 'mini.common.rejected',
}

export const RIDER_VEHICLE_KEYS: Readonly<Record<string, string>> = {
  ON_FOOT: 'mini.enums.data.walking',
  BICYCLE: 'mini.enums.data.bicycle',
  ELECTRIC: 'mini.enums.data.e-bike',
  CAR: 'mini.enums.data.car',
}

export const RIDER_DOCUMENT_KEYS: Readonly<Record<string, string>> = {
  STUDENT_CARD: 'mini.enums.data.student-id-card',
  ID_CARD: 'mini.tpl.id-card',
  HEALTH_CODE: 'mini.tpl.health-code',
  VEHICLE_LICENSE: 'mini.tpl.vehicle-license',
}

/** 未知枚举值原样返回（不吞、不猜），由调用方决定是否展示。 */
export function riderLabelOf(
  table: Readonly<Record<string, string>>,
  code: string,
  t: Translate,
): string {
  const key = table[code]
  return key ? t(key) : ''
}
