/**
 * P0-4: 通知点击跳转统一映射 — pages/message 与 pages/notification 共用。
 * 此前两页各自维护映射且互相矛盾（同为"赞"一页跳用户主页、一页跳帖子详情；
 * "评论"在 message 页落到聊天列表）。现收敛为单一映射函数。
 *
 * Remind.type 口径（对齐后端 NotificationConsumer.persistAndPush 的 remindType）:
 *   1 私信 | 2 点赞 | 3 评论 | 4 关注 | 5 订单状态 | 6 支付结果 | 7 系统+@提及 | 8 跑腿
 *
 * relateId（bizId）写入口径:
 *   2/3/7(提及) → 帖子 contentId；4 → 关注者 uid；5/6 → 订单/业务ID；8 → 订单或骑手ID（语义混用）
 *
 * 原则: 点击只直达"已验证存在"的目标页（app.config.ts 已注册）；
 *       无法可靠直达的回落到合理列表页或仅标记已读不跳转。
 */

/** 已验证存在的目标页路径 */
export const REMIND_ROUTES = {
  CHAT: '/pages/chat/index',
  CHAT_LIST: '/pages/chat-list/index',
  CONTENT_DETAIL: '/pages/content-detail/index',
  USER_HOME: '/pages/user-home/index',
  ERRAND_MY_ORDERS: '/package_errand/pages/my-orders/index',
  SECONDHAND_DETAIL: '/package_trade/pages/secondhand/detail',
} as const

export interface RemindRouteInput {
  /** Remind.type: 1私信/2点赞/3评论/4关注/5订单/6支付/7系统+@提及/8跑腿 */
  type: number
  /** Remind.relateId（写入侧 bizId） */
  relateId?: string
  /** Remind.fromUserId — 通知执行者 */
  fromUserId?: string
}

/**
 * 解析通知点击目标。返回 Taro.navigateTo 可用的页面路径；
 * 返回 null 表示该通知没有可靠的直达目标（调用方仅标记已读、不跳转）。
 */
export const resolveRemindRoute = ({ type, relateId, fromUserId }: RemindRouteInput): string | null => {
  switch (type) {
    case 1: // 私信 → 与发送者的聊天页；缺发送者ID回落会话列表
      return fromUserId ? `${REMIND_ROUTES.CHAT}?userId=${fromUserId}` : REMIND_ROUTES.CHAT_LIST
    case 2: // 点赞 → 帖子详情（点赞评论的通知 relateId 已统一为内容ID）
    case 3: // 评论/回复 → 帖子详情
    case 7: // @提及 → 帖子详情（系统公告的 relateId 非内容ID时由详情页"帖子不存在"兜底）
      return relateId ? `${REMIND_ROUTES.CONTENT_DETAIL}?id=${relateId}` : null
    case 4: // 关注 → 对方个人主页
      return fromUserId ? `${REMIND_ROUTES.USER_HOME}?userId=${fromUserId}` : null
    case 5: // 订单状态（P2-9.4 降价提醒等）: relateId 为二手商品ID → 二手详情页
      return relateId ? `${REMIND_ROUTES.SECONDHAND_DETAIL}?itemId=${relateId}` : null
    case 8: // 跑腿: relateId 可能是骑手ID（不一定是订单ID）→ 回落跑腿"我的订单"列表
      return REMIND_ROUTES.ERRAND_MY_ORDERS
    default:
      return null
  }
}
