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

/**
 * 解析"出价已被接受"系统文本消息中的金额；非接受通知返回 null。
 * V4-R2-1: acceptOfferAndUpdatePrice 成功后服务端发送文本消息
 * "卖家已接受出价 ¥12.50，请尽快下单。"；兼容旧版文案"卖家已接受您的出价 ¥12.5，请尽快下单。"
 */
export function parseOfferAcceptedPrice(content: string | undefined | null): number | null {
  if (!content) return null
  const m = content.match(/已接受.*?出价[^0-9]*¥\s*([0-9]+(?:\.[0-9]+)?)/)
  if (!m) return null
  const price = Number(m[1])
  return Number.isFinite(price) && price > 0 ? price : null
}

/**
 * 出价卡片是否已被接受（V4-R2-1，纯前端推断，无 schema 变更）：
 * 同一会话中该出价消息之后（index 更大 = 时间更晚）存在金额匹配的"已接受"系统文本消息。
 * 仅统计文本消息（messageType 0/1 或缺失），出价/商品卡片消息不参与匹配。
 *
 * 局限（可接受）：金额相同的多次出价会被一并标记为已接受；会话参与者手打同款文案也会触发 —
 * 仅影响展示层（按钮禁用），资金安全仍由后端 accept 五重校验兜底。
 * 消息列表须按时间正序（loadSecondhandMessages 已 reverse）。
 */
export function isOfferAccepted(
  messages: {
    id?: string
    senderId?: string
    messageContent?: string
    messageType?: number
    offerState?: number
    createTime?: string
  }[],
  offerIndex: number,
): boolean {
  const offer = messages[offerIndex]
  if (!offer) return false
  // V45: prefer the persisted state; the notice scan remains for pre-V45 rows.
  if (offer.offerState === 1) return true
  const payload = parseOfferContent(offer.messageContent)
  if (!payload) return false
  for (let i = offerIndex + 1; i < messages.length; i++) {
    const msg = messages[i]
    if (!msg || msg.messageType === 2 || msg.messageType === 10) continue
    const acceptedPrice = parseOfferAcceptedPrice(msg.messageContent)
    if (acceptedPrice !== null && Math.abs(acceptedPrice - payload.price) < 0.005) return true
  }
  return false
}
