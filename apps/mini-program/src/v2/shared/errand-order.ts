/**
 * 跑腿订单展示词表（2026-11-11）。
 *
 * 原生页与低代码卡片共用同一份 code → i18n key 映射，避免 11 个状态的中文名在两侧漂移。
 * 这里只放**展示键**，不放状态机：合法迁移仍只由服务端 `ErrandOrderState.canMoveTo` 判定。
 */

/** ErrandOrderState V4 11 值，逐值对应服务端状态，不折叠。 */
export const ERRAND_ORDER_STATE_KEYS: Record<string, string> = {
  UNPAID: 'mini.enums.data.awaiting-payment',
  PAID: 'mini.enums.data.awaiting-acceptance',
  ACCEPTED: 'mini.enums.data.accepted-2',
  PICKED_UP: 'mini.enums.data.picked-up',
  DELIVERED_AWAITING_CONFIRMATION: 'mini.enums.data.awaiting-receipt-confirmation',
  COMPLETED_MANUAL: 'mini.enums.data.rider-completed',
  COMPLETED_AUTO: 'mini.enums.data.auto-completed-by-system',
  COMPLETED_ADMIN: 'mini.enums.data.completed-by-admin',
  CANCELLED: 'mini.common.cancelled',
  DISPUTED: 'mini.enums.data.issue-in-progress',
  POST_COMPLETION_DISPUTE: 'mini.enums.data.after-sales-in-progress',
}

/** 服务类型（契约 serviceType）。 */
export const ERRAND_ORDER_SERVICE_KEYS: Record<string, string> = {
  PICKUP_PACKAGE: 'mini.enums.data.parcel-pickup',
  DELIVER_PACKAGE: 'mini.enums.data.parcel-drop-off',
  BUY_ERRAND: 'mini.enums.data.purchase-on-behalf',
  QUEUE: 'mini.enums.data.queue-service',
  OTHER: 'mini.enums.data.other-errand',
}

/** 物品类型（契约 ErrandItemType）。 */
export const ERRAND_ORDER_ITEM_KEYS: Record<string, string> = {
  CATERING: 'mini.enums.data.food-delivery',
  DOCUMENT: 'mini.enums.data.documents',
  FRESH: 'mini.enums.data.fresh-food',
  CAKE: 'mini.enums.data.cake',
  FLOWER: 'mini.enums.data.flowers',
  DIGITAL: 'mini.enums.data.digital',
  CLOTHING: 'mini.enums.data.apparel',
  EXPRESS: 'mini.enums.data.parcel-pickup-2',
  OTHER: 'mini.enums.data.other',
}

/** 来源单类型（V154，只展示，不驱动来源单状态）。 */
export const ERRAND_ORDER_SOURCE_KEYS: Record<string, string> = {
  SECONDHAND_ORDER: 'mini.tpl.source-secondhand-order',
}

/**
 * code 有登记键就走翻译；未登记（服务端新增枚举而客户端还没跟上）原样返回 code，
 * 不猜中文、不吞成空串。
 */
export function errandLabelOf(
  keys: Readonly<Record<string, string>>,
  code: unknown,
  t: (key: string) => string,
): string {
  const value = typeof code === 'string' ? code : ''
  if (!value) return ''
  const key = keys[value]
  return key ? t(key) : value
}
