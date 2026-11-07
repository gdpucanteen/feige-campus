<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-re feige-page">
    <view class="v2-re__topbar">
      <view class="v2-re__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-re__back-icon" /></view>
      <text class="v2-re__title">{{ t('mini.errandEarnings.pageTitle') }}</text>
      <view class="v2-re__topbar-spacer" />
    </view>

    <view v-if="pageState === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.common.loading') }}</text></view>
    <feige-error-phase v-else-if="pageState === 'error'" :text="pageErrorText" :kind="pageErrorKind" @retry="load" />

    <template v-else>
      <!-- 收入汇总：可提现余额（钱包）+ 今日/7天/30天/累计 lifetime（骑手收益桶，同口径完结结算聚合）。 -->
      <view class="v2-re__summary">
        <text class="v2-re__summary-label">{{ t('mini.errandEarnings.availableBalance') }}</text>
        <text v-if="wallet" class="v2-re__summary-balance feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
        <text v-else class="v2-re__summary-balance v2-re__summary-balance--muted">{{ t('mini.common.notSet') }}</text>
        <view class="v2-re__buckets">
          <view class="v2-re__bucket">
            <text class="v2-re__bucket-label">{{ t('mini.errandEarnings.today', { count: earnings?.today.completedCount ?? 0, yuan: earningsYuan(earnings?.today.incomeMinor ?? 0) }) }}</text>
          </view>
          <view class="v2-re__bucket">
            <text class="v2-re__bucket-label">{{ t('mini.errandEarnings.week', { count: earnings?.week.completedCount ?? 0, yuan: earningsYuan(earnings?.week.incomeMinor ?? 0) }) }}</text>
          </view>
          <view class="v2-re__bucket">
            <text class="v2-re__bucket-label">{{ t('mini.errandEarnings.month', { count: earnings?.month.completedCount ?? 0, yuan: earningsYuan(earnings?.month.incomeMinor ?? 0) }) }}</text>
          </view>
        </view>
        <view class="v2-re__cumulative">
          <text class="v2-re__cumulative-label">{{ t('mini.errandEarnings.cumulative') }}</text>
          <text class="v2-re__cumulative-value">{{ t('mini.errandEarnings.cumulativeValue', { count: earnings?.lifetime.completedCount ?? 0, yuan: earningsYuan(earnings?.lifetime.incomeMinor ?? 0) }) }}</text>
        </view>
      </view>

      <!-- 配送明细：骑手接单游标列表；riderEarningAmountMinor 缺席 = 未结算，如实标注待结算。 -->
      <view class="v2-re__section-head">
        <text class="v2-re__section-title">{{ t('mini.errandEarnings.commissionList') }}</text>
      </view>
      <view v-if="orders.length === 0" class="v2-re__empty">{{ t('mini.errandEarnings.noCommissionOrders') }}</view>
      <view v-for="item in orders" :key="item.id" class="v2-re__card">
        <view class="v2-re__row">
          <text class="v2-re__order-title">{{ item.itemDescription || [item.pickupLocation, item.dropoffLocation].filter(Boolean).join(' → ') || t('mini.errandEarnings.emptyOrder') }}</text>
          <text v-if="item.riderEarningAmountMinor !== undefined" class="v2-re__order-fee feige-num">+{{ formatMoney(item.riderEarningAmountMinor, item.currency) }}</text>
          <text v-else class="v2-re__order-fee v2-re__order-fee--pending">{{ t('mini.errandEarnings.pendingSettlement') }}</text>
        </view>
        <view class="v2-re__row v2-re__row--sub">
          <text class="v2-re__order-time">{{ formatDateTime(item.createdAt) }}</text>
          <text v-if="item.riderEarningAmountMinor !== undefined" class="v2-re__order-settled">{{ t('mini.errandEarnings.settled') }}</text>
        </view>
      </view>
      <view v-if="ordersLoadingMore" class="feige-more">{{ t('mini.wallet.loadingMore') }}</view>
      <view v-else-if="ordersMoreError" class="feige-more feige-more--error" @tap="loadMoreOrders">{{ ordersMoreError }} · {{ t('mini.wallet.retrySuffix') }}</view>
      <view v-else-if="ordersExhausted && orders.length > 0" class="feige-more feige-more--end">{{ t('mini.wallet.exhausted') }}</view>

      <!-- 提现记录：最近 N 条 + 去提现（提现表单在 wallet-withdraw，记录全量在 withdrawals 页）。 -->
      <view class="v2-re__section-head">
        <text class="v2-re__section-title">{{ t('mini.errandEarnings.withdrawals') }}</text>
        <view class="v2-re__cta feige-press" @tap="goWithdraw">{{ t('mini.errandEarnings.goWithdraw') }}</view>
      </view>
      <view v-if="withdrawals.length === 0" class="v2-re__empty">{{ t('mini.errandEarnings.noWithdrawals') }}</view>
      <view v-for="item in withdrawals" :key="item.id" class="v2-re__card">
        <view class="v2-re__row">
          <text class="v2-re__order-fee feige-num">−{{ formatMoney(item.amountMinor, item.currency) }}</text>
          <text class="v2-re__withdraw-status" :class="withdrawStatusClass(item.status)">{{ withdrawStatusLabel(item.status) }}</text>
        </view>
        <view class="v2-re__row v2-re__row--sub">
          <text class="v2-re__order-time">{{ formatDateTime(item.createdAt) }}</text>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 骑手收益页（2026-10-28）：收入汇总 + 配送明细（每单佣金）+ 提现记录。
 * 契约现状如实标注：
 *  - 可提现余额 = 钱包 getWallet().availableAmountMinor；
 *  - 今日/近7天/近30天 = GET /errand/riders/me/earnings 三桶（完结单结算口径）；
 *  - 每单佣金 = errandOrdersPager({ role: 'RIDER' }) 的 riderEarningAmountMinor（缺席=待结算）；
 *  - 提现记录 = withdrawalsPager（全量页见 pages-trade/withdrawals）；
 *  - 全周期累计收入 = 同一端点 lifetime 桶（bucketOf(actor, EPOCH)，与今/周/月同口径完结结算聚合）。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { getWallet, withdrawalsPager, type WithdrawalOrder } from '../../services/api/money'
import { errandOrdersPager, getMyRiderEarnings, type ErrandOrder, type ErrandRiderEarningsView } from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatMoney, formatYuanMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const pageState = ref<PagePhase>('loading')
const pageErrorText = ref('')
const pageErrorKind = ref<PageErrorKind>('error')
const wallet = ref<Awaited<ReturnType<typeof getWallet>> | null>(null)
const earnings = ref<ErrandRiderEarningsView | null>(null)
const orders = ref<ErrandOrder[]>([])
const withdrawals = ref<WithdrawalOrder[]>([])
const ordersLoadingMore = ref(false)
const ordersMoreError = ref('')
const ordersExhausted = ref(false)
let ordersPager: ReturnType<typeof errandOrdersPager> | null = null

function earningsYuan(minor: number): string {
  // P2 修复（2026-11-07）：浮点除法换算退出金额链路
  return formatYuanMinor(minor)
}

function withdrawStatusLabel(status: string): string {
  if (status === 'REQUESTED') return t('mini.withdrawals.status.REQUESTED')
  if (status === 'PAID') return t('mini.withdrawals.status.PAID')
  return t('mini.withdrawals.status.FAILED')
}
function withdrawStatusClass(status: string): string {
  if (status === 'REQUESTED') return 'v2-re__withdraw-status--pending'
  if (status === 'PAID') return 'v2-re__withdraw-status--paid'
  return 'v2-re__withdraw-status--failed'
}

async function load(): Promise<void> {
  pageState.value = 'loading'; pageErrorText.value = ''
  ordersPager = errandOrdersPager({ role: 'RIDER', limit: 20 })
  try {
    // 三路并行：钱包/收益桶/明细首屏/提现记录；任一路失败不拖垮整页（明细失败才算页级错误）。
    const [walletResult, earningsResult, orderPage, withdrawPage] = await Promise.allSettled([
      getWallet(),
      getMyRiderEarnings(),
      ordersPager.next(),
      withdrawalsPager({ limit: 5 }).next(),
    ])
    if (walletResult.status === 'fulfilled') wallet.value = walletResult.value
    if (earningsResult.status === 'fulfilled') earnings.value = earningsResult.value
    withdrawals.value = withdrawPage.status === 'fulfilled' ? withdrawPage.value?.items ?? [] : []
    if (orderPage.status === 'rejected') {
      pageErrorText.value = errorTextOf(orderPage.reason)
      pageErrorKind.value = 'error'
      pageState.value = 'error'
      return
    }
    orders.value = orderPage.value?.items ?? []
    ordersExhausted.value = !orderPage.value?.hasMore
    pageState.value = 'success'
  } catch (cause) {
    pageErrorText.value = errorTextOf(cause)
    pageErrorKind.value = 'error'
    pageState.value = 'error'
  }
}

async function loadMoreOrders(): Promise<void> {
  if (!ordersPager || ordersLoadingMore.value || ordersExhausted.value || pageState.value !== 'success') return
  ordersLoadingMore.value = true; ordersMoreError.value = ''
  try {
    const page = await ordersPager.next()
    if (!page) return
    orders.value = [...orders.value, ...page.items]
    ordersExhausted.value = !page.hasMore
  } catch (cause) {
    ordersMoreError.value = errorTextOf(cause, t('mini.wallet.error.loadMoreFailed'))
  } finally {
    ordersLoadingMore.value = false
  }
}

function goBack(): void {
  Taro.navigateBack().catch(() => Taro.navigateTo({ url: '/v2/pages/profile/index' }))
}
function goWithdraw(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/wallet-withdraw/index' }).catch(() => undefined)
}

useReachBottom(() => { void loadMoreOrders() })
onMounted(() => { void load() })
</script>

<style lang="scss">
.v2-re { min-height: 100vh; background: var(--feige-bg); padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx); box-sizing: border-box; }
.v2-re__topbar { position: sticky; top: 0; z-index: 20; display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 0 12rpx; background: var(--feige-bg); }
.v2-re__back { display: flex; padding: 8rpx; }
.v2-re__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-re__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-re__topbar-spacer { flex-shrink: 0; width: 56rpx; height: 1rpx; }

.v2-re__summary { margin-top: 20rpx; padding: 32rpx 28rpx; background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg); display: flex; flex-direction: column; gap: 12rpx; }
.v2-re__summary-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-re__summary-balance { font-size: calc(52rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); }
.v2-re__summary-balance--muted { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 500; color: var(--feige-text-tertiary); }
.v2-re__buckets { display: flex; gap: 20rpx; margin-top: 16rpx; padding-top: 20rpx; border-top: 1rpx solid var(--feige-hairline); }
.v2-re__bucket { flex: 1; display: flex; flex-direction: column; gap: 6rpx; }
.v2-re__bucket-amount { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-re__bucket-label { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-re__cumulative { display: flex; align-items: center; justify-content: space-between; margin-top: 8rpx; }
.v2-re__cumulative-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-re__cumulative-value { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }

.v2-re__section-head { display: flex; align-items: center; justify-content: space-between; margin: 32rpx 4rpx 12rpx; }
.v2-re__section-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-re__cta { padding: 8rpx 24rpx; border-radius: var(--feige-radius-full); background: var(--feige-cta); color: #fff; font-size: calc(23rpx * var(--feige-font-scale, 1)); font-weight: 600; }

.v2-re__card { margin-top: 16rpx; padding: 24rpx 28rpx; background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg); display: flex; flex-direction: column; gap: 10rpx; }
.v2-re__row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.v2-re__row--sub { margin-top: 2rpx; }
.v2-re__order-title { flex: 1; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.4; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-re__order-fee { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-success); }
.v2-re__order-fee--pending { font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 500; color: var(--feige-text-tertiary); }
.v2-re__order-time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-re__order-settled { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
.v2-re__withdraw-status { font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; padding: 4rpx 16rpx; border-radius: var(--feige-radius-full); }
.v2-re__withdraw-status--pending { color: var(--feige-warning, #b26a00); background: rgba(178, 106, 0, 0.12); }
.v2-re__withdraw-status--paid { color: var(--feige-success); background: rgba(52, 168, 83, 0.12); }
.v2-re__withdraw-status--failed { color: var(--feige-danger); background: rgba(216, 65, 65, 0.12); }
.v2-re__empty { padding: 40rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
</style>
