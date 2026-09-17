/**
 * P1-3: 跑腿订单时间线构建（纯函数，供 errand-detail 页面与单测复用）
 *
 * 节点: 发布 → 支付 → 接单 → 完成
 * 时间来源（后端 ErrandOrder 实体）:
 *   发布 = createTime；支付 = 无独立时间字段（显示 "—"）；
 *   接单 = startTime（acceptErrand/assignRider CAS 时写入）；完成 = finishTime（confirmFinish CAS 时写入）
 * 字段缺失的时间点显示 null（页面渲染 "—"）。
 */

export interface ErrandTimelineInput {
  orderState: number
  createTime?: string | null
  startTime?: string | null
  finishTime?: string | null
}

export interface ErrandTimelineNode {
  key: 'publish' | 'pay' | 'accept' | 'finish'
  /** label 为 i18n key，页面用 t() 渲染 */
  label: string
  /** 缺失时为 null，页面渲染 "—" */
  time: string | null
  /** 该节点是否已达成（决定圆点高亮） */
  done: boolean
}

/** 订单状态码（对齐后端 ErrandOrderState：0待支付/1已支付/2已接单/5已完成/7申诉中/10已取消/99异常） */
const STATE_PENDING = 0
const STATE_ACCEPTED = 2
const STATE_FINISHED = 5
const STATE_APPEALING = 7
const STATE_CANCELLED = 10

export function buildErrandTimeline(input: ErrandTimelineInput): ErrandTimelineNode[] {
  const state = input.orderState
  // 已取消的订单无法从状态推断是否支付过（可由 PENDING/PAID/ACCEPTED 取消而来），节点全部不点亮
  const paidReached = state !== STATE_PENDING && state !== STATE_CANCELLED && state !== 99
  // APPEALING 只能从 ACCEPTED/FINISHED 发起，接单必然发生过；其余按状态递进
  const acceptReached = state === STATE_ACCEPTED || state === STATE_FINISHED || state === STATE_APPEALING
  const finishReached = state === STATE_FINISHED || !!input.finishTime

  return [
    {
      key: 'publish',
      label: '发布',
      time: input.createTime || null,
      done: true,
    },
    {
      key: 'pay',
      label: '支付',
      time: null, // 后端无支付时间字段
      done: paidReached,
    },
    {
      key: 'accept',
      label: '接单',
      time: input.startTime || null,
      done: acceptReached || !!input.startTime,
    },
    {
      key: 'finish',
      label: '完成',
      time: input.finishTime || null,
      done: finishReached,
    },
  ]
}

/**
 * 分享标题（跑腿单摘要）：标题超长截断 + 金额
 */
export function buildErrandShareTitle(detail?: { orderTitle?: string; orderCost?: number } | null): string {
  if (!detail || !detail.orderTitle) return '肥哥校园 · 跑腿订单'
  const cost = typeof detail.orderCost === 'number' && detail.orderCost > 0 ? ` ¥${detail.orderCost}` : ''
  const title = detail.orderTitle.length > 20 ? `${detail.orderTitle.slice(0, 20)}…` : detail.orderTitle
  return `【跑腿】${title}${cost}`
}
