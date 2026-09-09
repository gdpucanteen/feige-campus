/**
 * 二手聊天出价消息工具 — V3-R2-1 议价端到端修复
 *
 * messageType=2（出价）消息的 messageContent 固定为
 * {"type":"offer","price":12.5,"itemId":"..."} JSON，由后端 /offer 端点构造。
 *
 * 约束：纯函数、零 Taro/Vue 依赖，便于 vitest 直接覆盖（同 order-console.utils 模式）。
 */

export interface OfferPayload {
  price: number
  itemId?: string
}

/**
 * 解析出价消息 content 为出价结构；
 * 非出价 JSON（历史脏数据、乐观更新期的纯文本标签）返回 null，调用方回退为原文本展示
 */
export function parseOfferContent(content: string | undefined | null): OfferPayload | null {
  if (!content) return null
  let raw: unknown
  try {
    raw = JSON.parse(content)
  } catch {
    return null
  }
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return null
  const obj = raw as Record<string, unknown>
  if (obj.type !== 'offer') return null
  const price = typeof obj.price === 'number' ? obj.price : Number(obj.price)
  if (!Number.isFinite(price) || price <= 0) return null
  const itemId = typeof obj.itemId === 'string' && obj.itemId ? obj.itemId : undefined
  return { price, itemId }
}

/** 出价展示金额（两位小数；非法输入回退 '0.00'，同 formatPrice 语义） */
export function formatOfferPrice(price: number): string {
  const value = Number(price)
  if (!Number.isFinite(value) || value <= 0) return '0.00'
  return value.toFixed(2)
}

/**
 * 卖家是否可对这条出价消息执行"接受改价"：
 * - 仅对方发来的（senderId ≠ 我）type=2 且能解析出价结构的消息；
 * - itemId 优先取消息内携带值，缺失时回退会话上下文商品
 *   （后端 acceptOfferAndUpdatePrice 会校验"只有卖家/商品发布者可改价"，此处仅做展示前置）。
 */
export function canAcceptOffer(
  msg: { senderId?: string; messageType?: number; messageContent?: string },
  currentUserId: string,
  contextItemId?: string,
): boolean {
  if (!currentUserId || msg.senderId === currentUserId) return false
  if (msg.messageType !== 2) return false
  const payload = parseOfferContent(msg.messageContent)
  if (!payload) return false
  return Boolean(payload.itemId || contextItemId)
}

/** 接受出价使用的商品ID：消息内 itemId 优先，回退会话上下文商品 */
export function offerItemId(payload: OfferPayload | null, contextItemId?: string): string {
  return payload?.itemId || contextItemId || ''
}
