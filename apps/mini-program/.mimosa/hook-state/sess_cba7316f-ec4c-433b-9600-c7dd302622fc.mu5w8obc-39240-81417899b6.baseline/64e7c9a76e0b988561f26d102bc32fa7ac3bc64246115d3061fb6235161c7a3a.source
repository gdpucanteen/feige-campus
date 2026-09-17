/**
 * 二手订单/商品操作台共享纯逻辑 — P0 升级第二部分（卖家履约操作台 + 订单中心重构）
 *
 * 设计约束：
 * - 纯函数、零 Taro/Vue 依赖，便于 vitest 直接覆盖（同 finance-detail.utils 模式）
 * - 状态机对齐后端 SecondhandServiceImpl：
 *   orderState: 0=在售 1=已预订(待支付) 2=已售出 3=已下架
 *   escrowState: 0=托管中(担保中) 1=已放款(交易完成) 2=已退款 3=退款申请中 4=仲裁中
 * - 超时规则：finishTime 起 7 天自动确认收货；appealTime 起 3 天退款未处理自动退款
 */

/** 页面列表项最小结构（SecondhandOrderResult 结构兼容，便于测试构造） */
export interface OrderLike {
  id: string
  orderState?: number
  escrowState?: number | null
  /** 支付完成时间（自动确认收货起点） */
  finishTime?: string | null
  /** 退款申请时间（3 天自动退款起点） */
  appealTime?: string | null
  /** PM-二手 P1: 卖家填写的发货/运单号（后端 delivery_no，真数据源替代本地标记） */
  deliveryNo?: string | null
  /** PM-二手 P1: 卖家标记发货时间（后端 delivered_time） */
  deliveredTime?: string | null
}

// ============ 买家侧状态 ============

export type BuyerOrderState =
  | 'unpaid'
  | 'receiving'
  | 'done'
  | 'refunded'
  | 'refund_pending'
  | 'arbitrating'
  | 'unknown'

/** 买家订单状态推导（对齐后端 CAS 状态机） */
export function deriveBuyerState(order: OrderLike): BuyerOrderState {
  if (order.orderState === 1 && (order.escrowState === null || order.escrowState === undefined)) return 'unpaid'
  if (order.orderState === 2) {
    switch (order.escrowState) {
      case 0: return 'receiving'
      case 1: return 'done'
      case 2: return 'refunded'
      case 3: return 'refund_pending'
      case 4: return 'arbitrating'
    }
  }
  return 'unknown'
}

export const BUYER_STATE_TEXT: Record<BuyerOrderState, string> = {
  unpaid: '待付款',
  receiving: '待收货',
  done: '已完成',
  refunded: '已退款',
  refund_pending: '退款待处理',
  arbitrating: '仲裁中',
  unknown: '未知',
}

// ============ 卖家侧（已售出订单）状态 ============

export type SellerSoldState =
  | 'shipping'
  | 'completed'
  | 'refunded'
  | 'refund_pending'
  | 'arbitrating'
  | 'unknown'

/** 卖家"已售出"订单担保状态推导 */
export function deriveSellerSoldState(escrowState?: number | null): SellerSoldState {
  switch (escrowState) {
    case 0: return 'shipping'
    case 1: return 'completed'
    case 2: return 'refunded'
    case 3: return 'refund_pending'
    case 4: return 'arbitrating'
    default: return 'unknown'
  }
}

export const SELLER_SOLD_STATE_TEXT: Record<SellerSoldState, string> = {
  shipping: '担保中',
  completed: '已成交',
  refunded: '已退款',
  refund_pending: '退款待处理',
  arbitrating: '仲裁中',
  unknown: '未知',
}

// ============ 状态色语义（页面映射到 --danger/--warning/--success/--accent/--text-tertiary） ============

export type StateTone = 'danger' | 'warning' | 'success' | 'muted' | 'accent'

export const BUYER_STATE_TONE: Record<BuyerOrderState, StateTone> = {
  unpaid: 'danger',
  receiving: 'warning',
  done: 'success',
  refunded: 'muted',
  refund_pending: 'warning',
  arbitrating: 'accent',
  unknown: 'muted',
}

export const SELLER_SOLD_STATE_TONE: Record<SellerSoldState, StateTone> = {
  shipping: 'warning',
  completed: 'success',
  refunded: 'muted',
  refund_pending: 'danger',
  arbitrating: 'accent',
  unknown: 'muted',
}

/** 商品级状态角标（收藏/历史 tab 的在售态） */
export function itemStateBadge(orderState?: number): { text: string; tone: StateTone } {
  switch (orderState) {
    case 0: return { text: '在售', tone: 'success' }
    case 1: return { text: '已预订', tone: 'warning' }
    case 2: return { text: '已售出', tone: 'muted' }
    case 3: return { text: '已下架', tone: 'muted' }
    default: return { text: '未知', tone: 'muted' }
  }
}

// ============ 担保时间线 ============

export const AUTO_CONFIRM_DAYS = 7
export const REFUND_AUTO_DAYS = 3
const DAY_MS = 24 * 60 * 60 * 1000

/** 解析 "yyyy-MM-dd HH:mm:ss"（iOS 需 T 分隔）为时间戳，非法返回 null */
function parseTime(time?: string | null): number | null {
  if (!time) return null
  const ts = new Date(time.replace(' ', 'T')).getTime()
  return Number.isNaN(ts) ? null : ts
}

/** 自 fromTime 起已过整天数（≥1），时间非法/未来返回 null */
export function elapsedDays(fromTime: string | null | undefined, now: number = Date.now()): number | null {
  const from = parseTime(fromTime)
  if (from === null || now < from) return null
  return Math.max(1, Math.floor((now - from) / DAY_MS))
}

/** 距 totalDays 期限剩余整天数（向上取整、保底 1），时间非法返回 null */
export function remainingDays(
  fromTime: string | null | undefined,
  totalDays: number,
  now: number = Date.now(),
): number | null {
  const from = parseTime(fromTime)
  if (from === null || now < from) return null
  const elapsed = (now - from) / DAY_MS
  return Math.max(1, Math.ceil(totalDays - elapsed))
}

export interface OrderTimelineHint {
  tone: StateTone
  text: string
  /**
   * 担保正常路径进度条（下单→担保中→已收货→放款 4 段）当前段下标；
   * 退款/仲裁分支无进度条，返回 null
   */
  stepIndex: number | null
}

/** 订单时间线提示文案（P0-7 担保流程透明化） */
export function orderTimeline(order: OrderLike, now: number = Date.now()): OrderTimelineHint {
  switch (deriveBuyerState(order)) {
    case 'unpaid':
      return { tone: 'danger', text: '请在 30 分钟内完成支付，超时订单将自动关闭', stepIndex: 0 }
    case 'receiving': {
      const left = remainingDays(order.finishTime, AUTO_CONFIRM_DAYS, now)
      return {
        tone: 'warning',
        text: left === null
          ? `担保中 · 平台托管货款，确认收货后打给卖家，${AUTO_CONFIRM_DAYS} 天内自动确认`
          : `担保中 · 剩 ${left} 天自动确认收货，确认后货款打给卖家`,
        stepIndex: 1,
      }
    }
    case 'refund_pending': {
      const left = remainingDays(order.appealTime, REFUND_AUTO_DAYS, now)
      return {
        tone: 'warning',
        text: left === null
          ? `退款申请处理中 · 卖家 ${REFUND_AUTO_DAYS} 天内不处理将自动退款`
          : `退款申请处理中 · 卖家 ${REFUND_AUTO_DAYS} 天内不处理将自动退款（剩 ${left} 天）`,
        stepIndex: null,
      }
    }
    case 'arbitrating':
      return { tone: 'accent', text: '平台仲裁中 · 客服将依据双方凭证定责，请留意站内通知', stepIndex: null }
    case 'refunded':
      return { tone: 'muted', text: '退款完成 · 货款已原路退回你的支付账户', stepIndex: null }
    case 'done':
      return { tone: 'success', text: '交易完成 · 货款已打给卖家，别忘了评价', stepIndex: 3 }
    default:
      return { tone: 'muted', text: '', stepIndex: null }
  }
}

// ============ 操作组推导 ============

export type SellerAction =
  | 'ship'            // 标记已发货（PUT /{id}/delivery 填写运单号，单号必填）
  | 'approveRefund'   // 同意退款
  | 'rejectRefund'    // 拒绝退款（理由必填）
  | 'bump'            // 擦亮
  | 'lowerPrice'      // 降价（PUT /{id}/price，服务端校验金额与本人商品）
  | 'offShelf'        // 下架
  | 'reviewBuyer'     // 评价买家
  | 'resell'          // 一键转卖

/** 卖家卡片操作组（P0-4 履约操作台） */
export function sellerItemActions(item: OrderLike, reviewed: boolean): SellerAction[] {
  if (item.orderState === 0) return ['bump', 'lowerPrice', 'offShelf']
  if (item.orderState === 2) {
    switch (deriveSellerSoldState(item.escrowState)) {
      case 'shipping': return ['ship']
      case 'refund_pending': return ['approveRefund', 'rejectRefund']
      case 'completed': {
        const actions: SellerAction[] = []
        if (!reviewed) actions.push('reviewBuyer')
        actions.push('resell')
        return actions
      }
      case 'refunded': return ['resell']
      default: return [] // 仲裁中/未知：只读，等待平台定责
    }
  }
  return []
}

export type BuyerAction = 'pay' | 'confirm' | 'refund' | 'arbitrate' | 'review' | 'errand'

/** 买家订单操作组 */
export function buyerOrderActions(state: BuyerOrderState, reviewed: boolean): BuyerAction[] {
  switch (state) {
    case 'unpaid': return ['pay']
    case 'receiving': return ['confirm', 'refund']
    case 'refund_pending': return ['arbitrate']
    case 'done': return reviewed ? [] : ['review']
    default: return []
  }
}

// ============ 发货单号校验（PM-二手 P1: 后端 PUT /{id}/delivery 已落地，替代 localStorage 临时标记） ============

/**
 * 解析发货单号输入: 去首尾空白后非空且 ≤64 字符返回合法单号，否则 null。
 * 后端 SecondhandServiceImpl.markDelivered 同规则校验（空拒/超64拒），
 * 此处提前挡一层减少无效请求（同 parseLowerPrice 模式）。
 */
export function parseDeliveryNo(input: string): string | null {
  const trimmed = (input || '').trim()
  if (!trimmed || trimmed.length > 64) return null
  return trimmed
}

/** 发货单号最大长度（对齐后端 delivery_no VARCHAR(64)） */
export const MAX_DELIVERY_NO_LENGTH = 64

// ============ 降价输入校验 ============

/**
 * 解析降价输入：合法金额（>0 且低于当前价）返回两位小数字符串；否则 null
 * 用于卖家"降价"操作台的前置校验（后端 PUT /{id}/price 已落地并复核，此处提前挡一层减少无效请求）
 */
export function parseLowerPrice(input: string, currentPrice: number | string | undefined | null): string | null {
  const trimmed = input.trim()
  if (!/^\d+(\.\d{1,2})?$/.test(trimmed)) return null
  const value = parseFloat(trimmed)
  if (!(value > 0)) return null
  const current = typeof currentPrice === 'string' ? parseFloat(currentPrice) : currentPrice
  if (typeof current !== 'number' || Number.isNaN(current) || value >= current) return null
  return value.toFixed(2)
}

// ============ 退款凭证 ============

export const MAX_REFUND_EVIDENCE = 6

/** 还能继续添加凭证图（后端 RefundRequestDTO 校验 ≤6 张） */
export function canAddEvidence(currentCount: number): boolean {
  return currentCount < MAX_REFUND_EVIDENCE
}

// ============ 乐观时间戳（V5-R2-F15） ============

/**
 * 当前本地时间，格式化为后端 LocalDateTime 同款 ISO 字符串（yyyy-MM-ddTHH:mm）。
 * 标记发货的乐观更新曾用 `new Date().toISOString()`（UTC）—— 刚发货时卡片时间早 8 小时，
 * 直到下次拉取才被服务端值纠正。本函数用页内 formatShortTime 同款"replace T + 截 16 位"口径
 * 直接输出本地时间，乐观值与服务端回读格式一致且无时区偏移。
 */
export function nowLocalDateTimeStr(now: Date = new Date()): string {
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}` +
    `T${pad(now.getHours())}:${pad(now.getMinutes())}`
}
