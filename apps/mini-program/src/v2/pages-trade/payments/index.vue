<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-payments feige-page">
    <FeigeTopbar :title="t('mini.payments.title')" fallback="/v2/pages-trade/wallet/index" />
    <text class="v2-payments__hint">{{ t('mini.payments.hint') }}</text>

    <FeigeSkeleton v-if="state === 'loading'" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-receipt-gray"
      :title="t('mini.payments.empty')"
    />

    <template v-else>
      <view v-for="item in items" :key="item.id" class="v2-payments__card feige-press" @tap="openDetail(item.id)">
        <view class="v2-payments__card-head">
          <text class="v2-payments__card-biz">{{ bizLabel(item.bizType) }}</text>
          <text class="v2-payments__card-status">{{ statusLabel(item.status) }}</text>
        </view>
        <text class="v2-payments__card-amount feige-num">{{ formatMoney(item.amountMinor, item.currency) }}</text>
        <view class="v2-payments__card-foot">
          <text class="v2-payments__card-meta">{{ channelLabel(item.channel) }}</text>
          <text class="v2-payments__card-meta">{{ formatDateTime(item.createdAt) }}</text>
        </view>
        <text v-if="item.refundedAmountMinor" class="v2-payments__card-refunded">
          {{ t('mini.payments.refunded', { p1: formatMoney(item.refundedAmountMinor, item.currency) }) }}
        </text>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.payments.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.payments.retrySuffix') }}</view>
      <view v-else-if="exhausted && items.length" class="feige-more feige-more--end">{{ t('mini.payments.exhausted') }}</view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { listPayments, type PaymentOrder } from '../../services/api/money'
import { describePageError, errorTextOf, formatDateTime, formatMoney, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/** 支付记录（2026-11-09）：`GET /api/v2/payments` 的页面出口，点卡片进支付/退款详情。 */
const { t } = useMiniI18n()
usePageTitle('mini.payments.title')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<PaymentOrder[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(true)
let cursor: string | undefined

const BIZ_LABELS: Record<PaymentOrder['bizType'], string> = {
  get WALLET_TOP_UP() { return t('mini.payments.biz.walletTopUp') },
  get VIP() { return t('mini.payments.biz.vip') },
  get AI_TOKEN() { return t('mini.payments.biz.aiToken') },
  get SCORE_REDEEM() { return t('mini.payments.biz.scoreRedeem') },
  get TIP() { return t('mini.payments.biz.tip') },
  get ERRAND() { return t('mini.payments.biz.errand') },
  get SECONDHAND() { return t('mini.payments.biz.secondhand') },
  get ACTIVITY() { return t('mini.payments.biz.activity') },
}
const STATUS_LABELS: Record<string, string> = {
  get CREATED() { return t('mini.payments.status.created') },
  get PAYING() { return t('mini.payments.status.paying') },
  get SUCCEEDED() { return t('mini.payments.status.succeeded') },
  get FAILED() { return t('mini.payments.status.failed') },
  get CLOSED() { return t('mini.payments.status.closed') },
  get REFUNDED() { return t('mini.payments.status.refunded') },
  get PARTIAL_REFUNDED() { return t('mini.payments.status.partialRefunded') },
}
const CHANNEL_LABELS: Record<string, string> = {
  get WECHAT() { return t('mini.payments.channel.wechat') },
  get TIANQUE() { return t('mini.payments.channel.tianque') },
  get WALLET() { return t('mini.payments.channel.wallet') },
  get OFFLINE() { return t('mini.payments.channel.offline') },
}

function bizLabel(value: PaymentOrder['bizType']): string { return BIZ_LABELS[value] ?? value }
function statusLabel(value: string): string { return STATUS_LABELS[value] ?? value }
function channelLabel(value: string): string { return CHANNEL_LABELS[value] ?? value }

function absorb(page: { items: PaymentOrder[]; nextCursor?: string | null }): void {
  items.value = [...items.value, ...page.items]
  cursor = page.nextCursor ?? undefined
  exhausted.value = !cursor
  state.value = items.value.length ? 'success' : 'empty'
}

async function load(): Promise<void> {
  state.value = 'loading'
  items.value = []
  cursor = undefined
  moreError.value = ''
  try {
    absorb(await listPayments({ limit: 20 }))
  } catch (cause) {
    state.value = 'error'
    const info = describePageError(cause, t('mini.payments.loadFailed'))
    errorKind.value = info.kind
    errorText.value = info.text
  }
}

async function loadMore(): Promise<void> {
  if (!cursor || loadingMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    absorb(await listPayments({ cursor, limit: 20 }))
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.payments.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

useReachBottom(() => { void loadMore() })

function openDetail(id: string): void {
  Taro.navigateTo({ url: `/v2/pages-trade/payments-detail/index?id=${id}` }).catch(() => undefined)
}

void load()
</script>

<style lang="scss">
.v2-payments {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 0 28rpx 80rpx;
  box-sizing: border-box;
}
/* 页头统一走 FeigeTopbar；页面留白对齐 28rpx（此前 24rpx，全站实测 28rpx = 361 宽） */
.v2-payments__hint { display: block; margin-bottom: 20rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
.v2-payments__empty-glyph { width: 56rpx; height: 56rpx; }
.v2-payments__card {
  margin-bottom: 18rpx;
  padding: var(--feige-card-pad);
  border: var(--feige-card-border-width) solid var(--feige-card-border-color);
  border-radius: var(--feige-card-radius);
  background: var(--feige-card-bg);
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.v2-payments__card-head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.v2-payments__card-biz { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; }
.v2-payments__card-status { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-payments__card-amount { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-payments__card-foot {
  display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  margin-top: 4rpx; padding-top: 12rpx;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-payments__card-meta,
.v2-payments__card-refunded { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
</style>
