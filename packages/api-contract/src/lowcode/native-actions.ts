/**
 * 原生业务动作注册表（低代码 → 原生页的唯一映射）。
 *
 * - 端侧动作执行器按这张表把 key 解析成登记路由与参数白名单；
 * - 发布前校验（packages/api-contract）与服务端预检（LowcodeSchemaPrecheck）都必须
 *   先核对 key 已登记、参数键在 allowedParams 内，未登记即拒绝——低代码页面永远不能
 *   直接写路由或任意参数；
 * - 新增动作必须先有真实原生页与参数契约，再登记到这里，三侧同增同减。
 */
export interface LowcodeNativeActionRegistration {
  key: string
  path: string
  requiresAuth: boolean
  /** 目标原生页接受的查询参数键；租户上下文字段永不允许出现在这里 */
  allowedParams: readonly string[]
}

export const LOWCODE_NATIVE_ACTIONS: readonly LowcodeNativeActionRegistration[] = [
  { key: 'auth:login:start', path: '/v2/pages/auth/index', requiresAuth: false, allowedParams: [] },
  { key: 'content:post:create', path: '/v2/pages/publish/index', requiresAuth: true, allowedParams: [] },
  { key: 'trade:secondhand:order-create', path: '/v2/pages-trade/secondhand-order/index', requiresAuth: true, allowedParams: ['listingId'] },
  { key: 'trade:secondhand:contact-dm', path: '/v2/pages/chat/index', requiresAuth: true, allowedParams: ['targetUserId'] },
  /** 私信：从消息列表进入"发起新私信"原生页（选人后建会话）。 */
  { key: 'social:dm:new', path: '/v2/pages-trade/dm-new/index', requiresAuth: true, allowedParams: [] },
  /** 私信：进入某个对端的原生聊天页（低代码会话记录页只读展示，回复交回原生页完成）。 */
  { key: 'social:dm:open', path: '/v2/pages/chat/index', requiresAuth: true, allowedParams: ['targetUserId'] },
  { key: 'trade:errand:order-create', path: '/v2/pages-trade/errand-publish/index', requiresAuth: true, allowedParams: ['sourceOrderId', 'listingId', 'pickupPoint', 'deliverToPoint', 'itemType', 'itemDescription', 'itemValueYuanText', 'tipYuanText'] },
  /** 活动详情页的报名入口：带 activityId 落到原生校园页的活动卡（真实报名在原生页完成）。 */
  { key: 'activity:signup:open', path: '/v2/pages-trade/campus/index', requiresAuth: true, allowedParams: ['activityId'] },
]

export function findLowcodeNativeAction(key: string): LowcodeNativeActionRegistration | null {
  return LOWCODE_NATIVE_ACTIONS.find((action) => action.key === key) ?? null
}
