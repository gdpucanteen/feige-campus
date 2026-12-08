/**
 * 低代码二手订单卡片列表（2026-11-11）。
 *
 * 只读展示「我买的 / 我卖的」真实订单事实：9 值状态、商品标题、订单号、买卖双方 handle、
 * 金额与退款额、交付方式与运单号、担保放款、时间线、自取地点、备注、跑腿关联、仲裁态。
 * 数据来自 `ds-secondhand-orders`（GET /api/v2/secondhand/orders），不是端上假数据。
 *
 * 边界：支付、发货、确认收货、退款申请/同意/拒绝/撤销、退货、完成放款、仲裁立案/举证
 * 全部回原生页——低代码没有这些写动作；卡片只抛一个“打开原生订单详情”的动作，
 * 不复制第二套状态机，也不伪造不可用的按钮。
 */
<template>
  <view class="lowcode-secondhand-order" @tap.stop>
    <text v-if="showTitle && titleText" class="lowcode-secondhand-order__title" :style="titleStyle">{{ titleText }}</text>

    <view v-if="visibleItems.length === 0" class="lowcode-secondhand-order__empty" :style="metaStyle">
      <text>{{ emptyText || t('mini.secondhandOrder.ordersEmpty') }}</text>
    </view>

    <view v-else class="lowcode-secondhand-order__list">
      <view
        v-for="item in visibleItems"
        :key="item.key"
        class="lowcode-secondhand-order__card"
        :style="cardStyle"
        @tap="open(item)"
      >
        <view class="lowcode-secondhand-order__head">
          <text class="lowcode-secondhand-order__state" :style="stateStyle">{{ item.stateLabel }}</text>
          <text v-if="showCounterparty && item.partyText" class="lowcode-secondhand-order__peer" :style="metaStyle">{{ item.partyText }}</text>
        </view>

        <text v-if="item.titleText" class="lowcode-secondhand-order__subject" :style="subjectStyle">{{ item.titleText }}</text>

        <view class="lowcode-secondhand-order__amount-row">
          <text v-if="showAmount && item.amountText" class="lowcode-secondhand-order__amount" :style="amountStyle">{{ item.amountText }}</text>
          <text v-if="showOrderNo && item.orderNoText" class="lowcode-secondhand-order__order-no" :style="metaStyle">{{ item.orderNoText }}</text>
        </view>

        <text v-if="showRefund && item.refundText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.refundText }}</text>
        <text v-if="showDelivery && item.deliveryText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.deliveryText }}</text>
        <text v-if="showDelivery && item.trackingText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.trackingText }}</text>
        <text v-if="showPickup && item.pickupText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.pickupText }}</text>
        <text v-if="showRemark && item.remarkText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.remarkText }}</text>
        <text v-if="showErrand && item.errandText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.errandText }}</text>
        <text v-if="showArbitration && item.arbitrationText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.arbitrationText }}</text>
        <text v-if="showArbitration && item.evidenceText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.evidenceText }}</text>
        <text v-if="showTimes && item.paymentText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.paymentText }}</text>
        <text v-if="showTimes && item.shipmentText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.shipmentText }}</text>
        <text v-if="showEscrow && item.autoReleaseText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.autoReleaseText }}</text>
        <text v-if="showEscrow && item.escrowText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.escrowText }}</text>
        <text v-if="showEscrow && item.payoutText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.payoutText }}</text>
        <text v-if="showTimes && item.timeText" class="lowcode-secondhand-order__meta" :style="metaStyle">{{ item.timeText }}</text>

        <view v-if="actionId" class="lowcode-secondhand-order__open-row">
          <text class="lowcode-secondhand-order__open" :style="openStyle">{{ openLabelText }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'
import {
  SECONDHAND_ARBITRATION_KEYS,
  SECONDHAND_DELIVERY_KEYS,
  SECONDHAND_ORDER_STATE_KEYS,
  secondhandLabelOf,
  evidenceDeadlineTextOf,
  paymentDeadlineTextOf,
  shipmentDeadlineTextOf,
  autoReleaseTextOf,
  payoutHoldTextOf,
} from '../../../shared/secondhand-order'

const { t } = useMiniI18n()

interface RawParty {
  handle?: unknown
}

interface RawItem {
  id?: unknown
  orderNo?: unknown
  listingId?: unknown
  listingTitle?: unknown
  state?: unknown
  amountMinor?: unknown
  refundAmountMinor?: unknown
  currency?: unknown
  escrowReleased?: unknown
  payoutHoldUntil?: unknown
  arbitrationState?: unknown
  /** 仲裁举证截止（V183）：服务端只在案子仍开着时下发，缺席即不展示。 */
  evidenceDeadline?: unknown
  /** 付款截止（V184）：仅待付款下发；后台设成"不自动关单"时缺席。 */
  paymentDeadlineAt?: unknown
  /** 发货截止：仅已付款未发货下发；后台设成 0 时缺席。 */
  shipmentDeadlineAt?: unknown
  /** 兜底放款截止（V183）：确认收货后钱还压在担保里时下发，已放款/退款在途时缺席。 */
  autoReleaseDeadlineAt?: unknown
  deliveryMode?: unknown
  trackingNo?: unknown
  remark?: unknown
  shipNote?: unknown
  pickupAddress?: unknown
  createdAt?: unknown
  paidAt?: unknown
  shippedAt?: unknown
  completedAt?: unknown
  buyer?: RawParty | null
  seller?: RawParty | null
  errand?: { orderNo?: unknown } | null
}

interface ViewItem {
  key: string
  titleText: string
  stateLabel: string
  partyText: string
  amountText: string
  orderNoText: string
  refundText: string
  deliveryText: string
  trackingText: string
  pickupText: string
  remarkText: string
  errandText: string
  arbitrationText: string
  evidenceText: string
  paymentText: string
  shipmentText: string
  autoReleaseText: string
  escrowText: string
  payoutText: string
  timeText: string
}

const props = withDefaults(
  defineProps<{
    items?: RawItem[]
    title?: string
    titleI18nKey?: string
    emptyText?: string
    emptyTextI18nKey?: string
    actionId?: string
    openLabel?: string
    openLabelI18nKey?: string
    showTitle?: boolean
    showOrderNo?: boolean
    showCounterparty?: boolean
    showAmount?: boolean
    showRefund?: boolean
    showDelivery?: boolean
    showEscrow?: boolean
    showTimes?: boolean
    showPickup?: boolean
    showArbitration?: boolean
    showErrand?: boolean
    showRemark?: boolean
    titleSize?: number | string
    titleColor?: string
    subjectSize?: number | string
    cardBackground?: string
    cardBorderWidth?: number
    cardBorderColor?: string
    cardRadius?: number
    cardPadding?: number
    stateSize?: number | string
    stateColor?: string
    stateBackground?: string
    stateRadius?: number
    metaSize?: number | string
    metaColor?: string
    amountSize?: number | string
    amountColor?: string
  }>(),
  {
    items: () => [],
    showTitle: true,
    showOrderNo: true,
    showCounterparty: true,
    showAmount: true,
    showRefund: true,
    showDelivery: true,
    showEscrow: true,
    showTimes: true,
    showPickup: true,
    showArbitration: true,
    showErrand: true,
    showRemark: true,
  },
)

const emit = defineEmits<{ (event: 'action', payload: Record<string, unknown>): void }>()

const textOf = (value: unknown): string => (typeof value === 'string' || typeof value === 'number' ? String(value) : '')

function localized(key: unknown, direct: unknown): string {
  const slug = textOf(key)
  if (slug) {
    const translated = t(slug)
    if (translated !== slug) return translated
  }
  return textOf(direct)
}

const titleText = computed(() => localized(props.titleI18nKey, props.title))
const emptyText = computed(() => localized(props.emptyTextI18nKey, props.emptyText))
const openLabelText = computed(
  () => localized(props.openLabelI18nKey, props.openLabel) || t('mini.secondhandOrder.openDetail'),
)

/** 金额最小单位 → 展示串；非数字（字段缺失/脏值）返回空，不凭空补 0。 */
function moneyText(minor: unknown, currency: unknown): string {
  if (typeof minor !== 'number' || !Number.isFinite(minor)) return ''
  const code = typeof currency === 'string' && currency ? currency : 'CNY'
  const symbol = code === 'CNY' ? '¥' : `${code} `
  return `${symbol}${(minor / 100).toFixed(2)}`
}

/** ISO 时间 → 月-日 时:分；解析失败原样返回，不显示“Invalid Date”。 */
function timeText(value: unknown): string {
  const raw = textOf(value)
  if (!raw) return ''
  const date = new Date(raw)
  if (Number.isNaN(date.getTime())) return raw
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

const visibleItems = computed<ViewItem[]>(() => {
  return props.items
    .filter((item) => item && typeof item === 'object')
    .map((item, index) => {
      const state = textOf(item.state)
      const delivery = textOf(item.deliveryMode)
      const arbitration = textOf(item.arbitrationState)
      const buyer = textOf(item.buyer?.handle)
      const seller = textOf(item.seller?.handle)
      const amount = moneyText(item.amountMinor, item.currency)
      const refund = moneyText(item.refundAmountMinor, item.currency)
      const refundMinor = typeof item.refundAmountMinor === 'number' ? item.refundAmountMinor : 0
      const errandNo = textOf(item.errand?.orderNo)
      const remark = textOf(item.remark)
      const shipNote = textOf(item.shipNote)
      const created = timeText(item.createdAt)
      const paid = timeText(item.paidAt)
      const shipped = timeText(item.shippedAt)
      const completed = timeText(item.completedAt)
      return {
        key: textOf(item.id) || textOf(item.orderNo) || `order-${index}`,
        titleText: textOf(item.listingTitle),
        stateLabel: secondhandLabelOf(SECONDHAND_ORDER_STATE_KEYS, state, t) || state,
        partyText: buyer && seller ? `${buyer} → ${seller}` : buyer || seller,
        amountText: amount,
        orderNoText: textOf(item.orderNo) ? `#${textOf(item.orderNo)}` : '',
        refundText: refund && refundMinor > 0
          ? t('mini.secondhandOrder.refundReturned', { amount: (refundMinor / 100).toFixed(2) })
          : '',
        deliveryText: delivery
          ? `${t('mini.tpl.delivery-mode')}${secondhandLabelOf(SECONDHAND_DELIVERY_KEYS, delivery, t) || delivery}`
          : '',
        trackingText: textOf(item.trackingNo) ? `${t('mini.tpl.tracking-no-2')}${textOf(item.trackingNo)}` : '',
        pickupText: textOf(item.pickupAddress) ? `${t('mini.tpl.pickup')}${textOf(item.pickupAddress)}` : '',
        remarkText: remark || shipNote,
        errandText: errandNo ? `${t('mini.tpl.errand-delivery')}${errandNo}` : '',
        arbitrationText: arbitration
          ? secondhandLabelOf(SECONDHAND_ARBITRATION_KEYS, arbitration, t) || arbitration
          : '',
        evidenceText: evidenceDeadlineTextOf(item.evidenceDeadline, t, timeText),
        paymentText: paymentDeadlineTextOf(item.paymentDeadlineAt, t, timeText),
        shipmentText: shipmentDeadlineTextOf(item.shipmentDeadlineAt, t, timeText),
        autoReleaseText: autoReleaseTextOf(item.autoReleaseDeadlineAt, t, timeText),
        escrowText: item.escrowReleased === true ? t('mini.tpl.escrow-released') : '',
        payoutText: payoutHoldTextOf(item.payoutHoldUntil, t, timeText),
        timeText: created
          ? `${t('mini.tpl.created')}${created}${paid ? ` · ${t('mini.tpl.paid-at')}${paid}` : ''}${
              shipped ? ` · ${t('mini.tpl.shipped-at')}${shipped}` : ''
            }${completed ? ` · ${t('mini.tpl.completed-at')}${completed}` : ''}`
          : '',
      }
    })
})

function open(item: ViewItem): void {
  if (!props.actionId) return
  emit('action', {
    actionId: props.actionId,
    event: 'tap',
    item: { id: item.key, state: item.stateLabel },
  })
}

function fontCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') {
    return Number.isFinite(value) && value > 0 ? `calc(${rpxLength(value)} * var(--feige-font-scale, 1))` : undefined
  }
  return value || undefined
}

const titleStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.titleSize) ? { fontSize: fontCss(props.titleSize) } : {}),
  ...(props.titleColor ? { color: props.titleColor } : {}),
}))
const subjectStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.subjectSize) ? { fontSize: fontCss(props.subjectSize) } : {}),
}))
const cardStyle = computed<CSSProperties>(() => ({
  ...(props.cardBackground ? { background: props.cardBackground } : {}),
  ...(props.cardBorderWidth !== undefined
    ? { border: `${rpxLength(props.cardBorderWidth)} solid ${props.cardBorderColor || 'var(--feige-divider-color)'}` }
    : {}),
  ...(props.cardRadius !== undefined ? { borderRadius: `${rpxLength(props.cardRadius)}` } : {}),
  ...(props.cardPadding !== undefined ? { padding: `${rpxLength(props.cardPadding)}` } : {}),
}))
const stateStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.stateSize) ? { fontSize: fontCss(props.stateSize) } : {}),
  ...(props.stateColor ? { color: props.stateColor } : {}),
  ...(props.stateBackground ? { background: props.stateBackground } : {}),
  ...(props.stateRadius !== undefined ? { borderRadius: `${rpxLength(props.stateRadius)}` } : {}),
}))
const metaStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}),
  ...(props.metaColor ? { color: props.metaColor } : {}),
}))
const amountStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.amountSize) ? { fontSize: fontCss(props.amountSize) } : {}),
  ...(props.amountColor ? { color: props.amountColor } : {}),
}))
const openStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}),
}))
</script>

<style>
.lowcode-secondhand-order { display: flex; flex-direction: column; gap: 14rpx; }
.lowcode-secondhand-order__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-secondhand-order__empty { padding: 40rpx; text-align: center; color: var(--feige-text-tertiary); }
.lowcode-secondhand-order__list { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-secondhand-order__card {
  display: flex; flex-direction: column; gap: 10rpx;
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.lowcode-secondhand-order__head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.lowcode-secondhand-order__state {
  padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface); color: var(--feige-text);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
}
.lowcode-secondhand-order__peer { color: var(--feige-text-tertiary); }
.lowcode-secondhand-order__subject {
  font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
  line-height: 1.45;
}
.lowcode-secondhand-order__amount-row { display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx; }
.lowcode-secondhand-order__amount {
  font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700;
  color: var(--feige-text); font-variant-numeric: tabular-nums;
}
.lowcode-secondhand-order__order-no { color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.lowcode-secondhand-order__meta {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55;
}
.lowcode-secondhand-order__open-row { display: flex; justify-content: flex-end; padding-top: 6rpx; }
.lowcode-secondhand-order__open { color: var(--feige-primary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>
