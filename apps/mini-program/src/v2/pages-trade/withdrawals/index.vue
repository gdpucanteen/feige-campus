<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-wds feige-page">
    <view class="v2-wds__topbar">
      <view class="v2-wds__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-wds__back-icon" /></view>
      <text class="v2-wds__title">{{ t('mini.withdrawals.title') }}</text>
      <view class="v2-wds__topbar-spacer" />
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.withdrawals.loading') }}</text></view>
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-receipt-indigo v2-wds__empty-glyph" /></view>
      <text class="feige-empty__title">{{ t('mini.withdrawals.empty') }}</text>
      <view class="v2-wds__new feige-press" @tap="goApply">{{ t('mini.withdrawals.reapply') }}</view>
    </view>

    <template v-else>
      <view v-for="item in items" :key="item.id" class="v2-wds__card">
        <view class="v2-wds__row">
          <text class="v2-wds__amount feige-num">{{ formatMoney(item.amountMinor, item.currency) }}</text>
          <text class="v2-wds__badge" :class="statusClass(item.status)">{{ statusLabel(item.status) }}</text>
        </view>
        <view class="v2-wds__row v2-wds__row--sub">
          <text class="v2-wds__time">{{ formatDateTime(item.createdAt) }}</text>
          <text v-if="item.paidAt" class="v2-wds__paid">{{ t('mini.withdrawals.paidAt', { time: formatDateTime(item.paidAt) }) }}</text>
        </view>
        <view v-if="item.status === 'FAILED' && item.reviewNote" class="v2-wds__reason">
          <text class="v2-wds__reason-label">{{ t('mini.withdrawals.reviewNoteLabel') }}</text>
          <text class="v2-wds__reason-text">{{ item.reviewNote }}</text>
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.wallet.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.wallet.retrySuffix') }}</view>
      <view v-else-if="exhausted" class="feige-more feige-more--end">{{ t('mini.wallet.exhausted') }}</view>

      <view class="v2-wds__new feige-press" @tap="goApply">{{ t('mini.withdrawals.reapply') }}</view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 提现记录（2026-10-28）：我的提现单游标列表。
 * 状态映射：REQUESTED=审核中(PENDING)、PAID=已打款(SETTLED)、FAILED=已失败/已驳回
 * (FAILED+REVERSED，含后台驳回，驳回原因回显自 reviewNote)。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { withdrawalsPager, type WithdrawalOrder } from '../../services/api/money'
import { errorTextOf, formatDateTime, formatMoney, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<WithdrawalOrder[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)
let pager: ReturnType<typeof withdrawalsPager> | null = null

// P2 修复（2026-11-06）：未知状态不再一律渲染"已失败"——新状态词表加入时老客户端
 // 会把中间态误标成终态。未知状态如实显示服务端原文 + 中性样式。
function statusLabel(status: string): string {
  if (status === 'REQUESTED') return t('mini.withdrawals.status.REQUESTED')
  if (status === 'PAID') return t('mini.withdrawals.status.PAID')
  if (status === 'FAILED') return t('mini.withdrawals.status.FAILED')
  return status
}
function statusClass(status: string): string {
  if (status === 'REQUESTED') return 'v2-wds__badge--pending'
  if (status === 'PAID') return 'v2-wds__badge--paid'
  if (status === 'FAILED') return 'v2-wds__badge--failed'
  return 'v2-wds__badge--pending'
}

async function load(): Promise<void> {
  state.value = 'loading'; moreError.value = ''; exhausted.value = false
  pager = withdrawalsPager({ limit: 20 })
  try {
    const page = await pager.next()
    items.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause); errorKind.value = 'error'; state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  loadingMore.value = true; moreError.value = ''
  try {
    const page = await pager.next()
    if (!page) return
    items.value = [...items.value, ...page.items]
    exhausted.value = !page.hasMore
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.wallet.error.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

function goBack(): void {
  Taro.navigateBack().catch(() => Taro.navigateTo({ url: '/v2/pages-trade/wallet/index' }))
}
function goApply(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/wallet-withdraw/index' }).catch(() => undefined)
}

useReachBottom(() => { void loadMore() })
onMounted(() => { void load() })
</script>

<style lang="scss">
.v2-wds { min-height: 100vh; background: var(--feige-bg); padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx); box-sizing: border-box; }
.v2-wds__topbar { position: sticky; top: 0; z-index: 20; display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 0 12rpx; background: var(--feige-bg); }
.v2-wds__back { display: flex; padding: 8rpx; }
.v2-wds__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-wds__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-wds__topbar-spacer { flex-shrink: 0; width: 56rpx; height: 1rpx; }

.v2-wds__card { margin-top: 20rpx; padding: 28rpx; background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg); display: flex; flex-direction: column; gap: 14rpx; }
.v2-wds__row { display: flex; align-items: center; justify-content: space-between; }
.v2-wds__row--sub { margin-top: 2rpx; }
.v2-wds__amount { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-wds__badge { font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; padding: 4rpx 16rpx; border-radius: var(--feige-radius-full); }
.v2-wds__badge--pending { color: var(--feige-warning, #b26a00); background: rgba(178, 106, 0, 0.12); }
.v2-wds__badge--paid { color: var(--feige-success); background: rgba(52, 168, 83, 0.12); }
.v2-wds__badge--failed { color: var(--feige-danger); background: rgba(216, 65, 65, 0.12); }
.v2-wds__time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wds__paid { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
.v2-wds__reason { display: flex; flex-direction: column; gap: 6rpx; padding-top: 12rpx; border-top: 1rpx solid var(--feige-hairline); }
.v2-wds__reason-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wds__reason-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); line-height: 1.5; }

.v2-wds__empty-glyph { width: 72rpx; height: 72rpx; }
.v2-wds__new { margin: 36rpx auto 0; display: block; width: 320rpx; height: 76rpx; line-height: 76rpx; text-align: center; background: var(--feige-cta); color: #fff; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
</style>
