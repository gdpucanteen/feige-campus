/**
 * 低代码跑腿订单卡片列表（2026-11-11）。
 *
 * 只读展示「我发布的 / 我接的」真实订单事实：11 值状态、服务类型、悬赏/骑手净额、
 * 取送点、物品、要求送达时间、双方 handle、创建时间。数据来自 `ds-errand-orders`
 * （GET /api/v2/errand/orders），不是端上假数据。
 *
 * 边界：接单、取货、送达、收货码、取消、争议、转单、证据墙、联系方式、定位
 * 全部回原生页——低代码没有这些写动作，卡片只抛一个“打开原生详情”的动作，
 * 不做第二套状态机、不伪造按钮。
 */
<template>
  <view class="lowcode-errand-order" @tap.stop>
    <text v-if="showTitle && titleText" class="lowcode-errand-order__title" :style="titleStyle">{{ titleText }}</text>

    <view v-if="visibleItems.length === 0" class="lowcode-errand-order__empty" :style="metaStyle">
      <text>{{ emptyText || t('mini.common.empty') }}</text>
    </view>

    <view v-else class="lowcode-errand-order__list">
      <view
        v-for="item in visibleItems"
        :key="item.key"
        class="lowcode-errand-order__card"
        :style="cardStyle"
        @tap="open(item)"
      >
        <view class="lowcode-errand-order__head">
          <text class="lowcode-errand-order__state" :style="stateStyle">{{ item.stateLabel }}</text>
          <text v-if="showParties && item.partyText" class="lowcode-errand-order__party" :style="metaStyle">{{ item.partyText }}</text>
        </view>

        <view class="lowcode-errand-order__amount-row">
          <text class="lowcode-errand-order__amount" :style="amountStyle">{{ item.rewardText }}</text>
          <text class="lowcode-errand-order__service" :style="metaStyle">{{ item.serviceLabel }}</text>
        </view>

        <text v-if="showRiderNet && item.riderNetText" class="lowcode-errand-order__meta" :style="metaStyle">{{ item.riderNetText }}</text>
        <text v-if="showLocations && item.pickupText" class="lowcode-errand-order__meta" :style="metaStyle">{{ item.pickupText }}</text>
        <text v-if="showLocations && item.dropoffText" class="lowcode-errand-order__meta" :style="metaStyle">{{ item.dropoffText }}</text>
        <text v-if="showItem && item.itemText" class="lowcode-errand-order__meta" :style="metaStyle">{{ item.itemText }}</text>
        <text v-if="showExpected && item.expectedText" class="lowcode-errand-order__meta" :style="metaStyle">{{ item.expectedText }}</text>
        <text v-if="showCreated && item.createdText" class="lowcode-errand-order__meta" :style="metaStyle">{{ item.createdText }}</text>

        <view v-if="actionId" class="lowcode-errand-order__open-row">
          <text class="lowcode-errand-order__open" :style="openStyle">{{ openLabelText }}</text>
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
  ERRAND_ORDER_ITEM_KEYS,
  ERRAND_ORDER_SERVICE_KEYS,
  ERRAND_ORDER_STATE_KEYS,
  errandLabelOf,
} from '../../../shared/errand-order'

const { t } = useMiniI18n()

interface RawItem {
  id?: unknown
  state?: unknown
  serviceType?: unknown
  rewardAmountMinor?: unknown
  riderEarningAmountMinor?: unknown
  currency?: unknown
  pickupLocation?: unknown
  dropoffLocation?: unknown
  itemType?: unknown
  itemDescription?: unknown
  itemValueMinor?: unknown
  expectedWindowEnd?: unknown
  createdAt?: unknown
  publisher?: { handle?: unknown } | null
  rider?: { handle?: unknown } | null
}

interface ViewItem {
  key: string
  stateLabel: string
  partyText: string
  rewardText: string
  serviceLabel: string
  riderNetText: string
  pickupText: string
  dropoffText: string
  itemText: string
  expectedText: string
  createdText: string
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
    showRiderNet?: boolean
    showLocations?: boolean
    showItem?: boolean
    showExpected?: boolean
    showCreated?: boolean
    showParties?: boolean
    titleSize?: number | string
    titleColor?: string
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
    showRiderNet: true,
    showLocations: true,
    showItem: true,
    showExpected: true,
    showCreated: true,
    showParties: true,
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
  () => localized(props.openLabelI18nKey, props.openLabel) || t('mini.errandOrder.openDetail'),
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
      const service = textOf(item.serviceType)
      const itemType = textOf(item.itemType)
      const publisher = textOf(item.publisher?.handle)
      const rider = textOf(item.rider?.handle)
      const reward = moneyText(item.rewardAmountMinor, item.currency)
      const riderNet = moneyText(item.riderEarningAmountMinor, item.currency)
      const itemValue = moneyText(item.itemValueMinor, item.currency)
      return {
        key: textOf(item.id) || `order-${index}`,
        stateLabel: errandLabelOf(ERRAND_ORDER_STATE_KEYS, state, t) || state,
        partyText: rider ? `${publisher} → ${rider}` : publisher,
        rewardText: reward ? `${t('mini.errandOrder.labelReward')}${reward}` : '',
        serviceLabel: errandLabelOf(ERRAND_ORDER_SERVICE_KEYS, service, t),
        riderNetText: riderNet ? `${t('mini.errandOrder.labelRiderNet')}${riderNet}` : '',
        pickupText: textOf(item.pickupLocation)
          ? `${t('mini.errandOrder.labelPickup')}${textOf(item.pickupLocation)}`
          : '',
        dropoffText: textOf(item.dropoffLocation)
          ? `${t('mini.errandOrder.labelDropoff')}${textOf(item.dropoffLocation)}`
          : '',
        itemText: itemType
          ? `${t('mini.errandOrder.labelItem')}${errandLabelOf(ERRAND_ORDER_ITEM_KEYS, itemType, t)}${
              textOf(item.itemDescription) ? ` · ${textOf(item.itemDescription)}` : ''
            }${itemValue ? ` · ${t('mini.errandOrder.labelValue')} ${itemValue}` : ''}`
          : '',
        expectedText: timeText(item.expectedWindowEnd)
          ? `${t('mini.errandOrder.expectedDeliveryPrefix')}${timeText(item.expectedWindowEnd)}`
          : '',
        createdText: timeText(item.createdAt)
          ? `${t('mini.tpl.created')}${timeText(item.createdAt)}`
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
.lowcode-errand-order { display: flex; flex-direction: column; gap: 14rpx; }
.lowcode-errand-order__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-errand-order__empty { padding: 40rpx; text-align: center; color: var(--feige-text-tertiary); }
.lowcode-errand-order__list { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-errand-order__card {
  display: flex; flex-direction: column; gap: 10rpx;
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.lowcode-errand-order__head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.lowcode-errand-order__state {
  padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface); color: var(--feige-text);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
}
.lowcode-errand-order__party { color: var(--feige-text-tertiary); }
.lowcode-errand-order__amount-row { display: flex; align-items: baseline; gap: 16rpx; }
.lowcode-errand-order__amount {
  font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700;
  color: var(--feige-text); font-variant-numeric: tabular-nums;
}
.lowcode-errand-order__service { color: var(--feige-text-secondary); }
.lowcode-errand-order__meta {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55;
}
.lowcode-errand-order__open-row { display: flex; justify-content: flex-end; padding-top: 6rpx; }
.lowcode-errand-order__open { color: var(--feige-primary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>
