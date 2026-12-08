<template>
  <view class="lowcode-wallet-ledger" :style="listStyle">
    <text v-if="title" class="lowcode-wallet-ledger__title" :style="titleStyle">{{ title }}</text>
    <view v-if="showAccount && accountView" class="lowcode-wallet-ledger__account">
      <view class="lowcode-wallet-ledger__account-cell">
        <text class="lowcode-wallet-ledger__account-label" :style="balanceStyle">{{ t('mini.wallet.available') }}</text>
        <text class="lowcode-wallet-ledger__account-value" :style="amountStyle">{{ moneyMinor(accountView.availableAmountMinor, accountView.currency) }}</text>
      </view>
      <view class="lowcode-wallet-ledger__account-cell">
        <text class="lowcode-wallet-ledger__account-label" :style="balanceStyle">{{ t('mini.wallet.frozen') }}</text>
        <text class="lowcode-wallet-ledger__account-value" :style="amountStyle">{{ moneyMinor(accountView.frozenAmountMinor, accountView.currency) }}</text>
      </view>
    </view>
    <view v-if="items.length === 0" class="lowcode-wallet-ledger__empty" :style="emptyStyle">
      <text>{{ emptyText || t('mini.wallet.ledgerEmpty') }}</text>
    </view>
    <view v-else class="lowcode-wallet-ledger__items">
      <view v-for="(item, index) in items" :key="String(item.entryId ?? item.id ?? index)" class="lowcode-wallet-ledger__row">
        <view class="lowcode-wallet-ledger__head">
          <text class="lowcode-wallet-ledger__category" :style="categoryStyle">{{ categoryOf(item) }}</text>
          <text class="lowcode-wallet-ledger__when" :style="whenStyle">{{ whenOf(item) }}</text>
        </view>
        <view class="lowcode-wallet-ledger__body">
          <text class="lowcode-wallet-ledger__amount" :class="directionClass(item)" :style="amountStyle">{{ amountOf(item) }}</text>
          <text v-if="showBalance && balanceOf(item)" class="lowcode-wallet-ledger__balance" :style="balanceStyle">
            {{ t('mini.wallet.balanceAfter', { amount: balanceOf(item) }) }}
          </text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
type Item = Record<string, unknown>

const props = withDefaults(
  defineProps<{
    items?: Item[]
    account?: Item | null
    availableAmountMinor?: number
    frozenAmountMinor?: number
    currency?: string
    showAccount?: boolean
    title?: string
    emptyText?: string
    showBalance?: boolean
    titleSize?: number | string
    titleColor?: string
    categorySize?: number | string
    categoryColor?: string
    amountSize?: number | string
    amountColor?: string
    cardRadius?: number
    cardPadding?: number
    cardBackground?: string
    cardBorderWidth?: number
    cardBorderColor?: string
  }>(),
  { items: () => [], account: null, showAccount: true, showBalance: true },
)

const textOf = (item: Item, key: string): string => {
  const value = item[key]
  return typeof value === 'string' || typeof value === 'number' ? String(value) : ''
}

/** 账户头既可整体绑定 account 对象，也可由三个字段分别绑定（模板走后者）。 */
const accountView = computed<Item | null>(() => {
  if (props.account && typeof props.account === 'object') return props.account
  if (props.availableAmountMinor !== undefined || props.frozenAmountMinor !== undefined) {
    return {
      availableAmountMinor: props.availableAmountMinor,
      frozenAmountMinor: props.frozenAmountMinor,
      currency: props.currency,
    }
  }
  return null
})

/** 金额一律按分单位整数展示；币种未知时保留原币种代码，不猜成人民币。 */
function moneyMinor(minor: unknown, currency?: unknown): string {
  if (typeof minor !== 'number' || !Number.isFinite(minor)) return ''
  const code = typeof currency === 'string' ? currency : ''
  const symbol = code === '' || code === 'CNY' ? '¥' : `${code} `
  return `${symbol}${(minor / 100).toFixed(2)}`
}

function moneyOf(item: Item, key: string): string {
  return moneyMinor(item[key], textOf(item, 'currency'))
}

function amountOf(item: Item): string {
  const money = moneyOf(item, 'amountMinor')
  if (!money) return ''
  const direction = textOf(item, 'direction').toUpperCase()
  if (direction === 'IN') return `+${money}`
  if (direction === 'OUT') return `-${money}`
  return money
}

function directionClass(item: Item): string {
  const direction = textOf(item, 'direction').toUpperCase()
  if (direction === 'IN') return 'lowcode-wallet-ledger__amount--in'
  if (direction === 'OUT') return 'lowcode-wallet-ledger__amount--out'
  return ''
}

const balanceOf = (item: Item): string => moneyOf(item, 'balanceAfterMinor')

/** 分类是契约枚举；命中语言包才显示译文，缺键时保留原枚举（不静默变空）。 */
function categoryOf(item: Item): string {
  const category = textOf(item, 'category')
  if (!category) return ''
  const key = `mini.wallet.category.${category}`
  const translated = t(key)
  return translated === key ? category : translated
}

/** 账本时间只做稳定展示：非法时间原样保留，不用当前时间冒充。 */
function whenOf(item: Item): string {
  const raw = textOf(item, 'occurredAt')
  if (!raw) return ''
  const parsed = new Date(raw)
  if (Number.isNaN(parsed.getTime())) return raw
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())} ${pad(parsed.getHours())}:${pad(parsed.getMinutes())}`
}

function fontCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') return Number.isFinite(value) && value > 0 ? `calc(${rpxLength(value)} * var(--feige-font-scale, 1))` : undefined
  return value || undefined
}

const listStyle = computed<CSSProperties>(() => {
  const style: CSSProperties = {}
  if (props.cardRadius !== undefined) style.borderRadius = `${rpxLength(props.cardRadius)}`
  if (props.cardPadding !== undefined) style.padding = `${rpxLength(props.cardPadding)}`
  if (props.cardBackground) style.background = props.cardBackground
  if (props.cardBorderWidth !== undefined && props.cardBorderWidth > 0) {
    style.border = `${rpxLength(props.cardBorderWidth)} solid ${props.cardBorderColor || 'var(--feige-border)'}`
  }
  return style
})
const titleStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.titleSize) ? { fontSize: fontCss(props.titleSize) } : {}),
  ...(props.titleColor ? { color: props.titleColor } : {}),
}))
const categoryStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.categorySize) ? { fontSize: fontCss(props.categorySize) } : {}),
  ...(props.categoryColor ? { color: props.categoryColor } : {}),
}))
const whenStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.categorySize) ? { fontSize: fontCss(props.categorySize) } : {}),
}))
const amountStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.amountSize) ? { fontSize: fontCss(props.amountSize) } : {}),
  ...(props.amountColor ? { color: props.amountColor } : {}),
}))
const balanceStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.categorySize) ? { fontSize: fontCss(props.categorySize) } : {}),
}))
const emptyStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.categorySize) ? { fontSize: fontCss(props.categorySize) } : {}),
}))
</script>

<style>
.lowcode-wallet-ledger { display: flex; flex-direction: column; gap: 12rpx; }
.lowcode-wallet-ledger__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-wallet-ledger__account { display: flex; gap: 32rpx; padding: 20rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-wallet-ledger__account-cell { display: flex; flex-direction: column; gap: 4rpx; }
.lowcode-wallet-ledger__account-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.lowcode-wallet-ledger__account-value { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); font-variant-numeric: tabular-nums; }
.lowcode-wallet-ledger__items { display: flex; flex-direction: column; }
.lowcode-wallet-ledger__row { display: flex; flex-direction: column; gap: 8rpx; padding: 18rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-wallet-ledger__row:last-child { border-bottom: 0; }
.lowcode-wallet-ledger__head, .lowcode-wallet-ledger__body { display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx; }
.lowcode-wallet-ledger__category { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.lowcode-wallet-ledger__when { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.lowcode-wallet-ledger__amount { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); font-variant-numeric: tabular-nums; }
.lowcode-wallet-ledger__amount--in { color: var(--feige-success-text); }
.lowcode-wallet-ledger__amount--out { color: var(--feige-danger-text); }
.lowcode-wallet-ledger__balance { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-variant-numeric: tabular-nums; }
.lowcode-wallet-ledger__empty { padding: 32rpx; text-align: center; color: var(--feige-text-tertiary); }
</style>
