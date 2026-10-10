<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-wallet feige-page">
    <view class="v2-wallet__topbar">
      <view class="v2-wallet__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-wallet__back-icon" /></view>
      <text class="v2-wallet__title">钱包</text>
    </view>

    <!-- 余额头：未开户（404）是合法状态——首笔充值时自动开户 -->
    <view class="v2-wallet__balance">
      <template v-if="wallet">
        <view class="v2-wallet__amount-row">
          <view class="v2-wallet__amount"><text class="v2-wallet__amount-value feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text><text class="v2-wallet__amount-label">可用</text></view>
          <view class="v2-wallet__amount"><text class="v2-wallet__amount-value feige-num">{{ formatMoney(wallet.frozenAmountMinor, wallet.currency) }}</text><text class="v2-wallet__amount-label">冻结</text></view>
        </view>
      </template>
      <view v-else-if="walletLoading" class="feige-phase"><view class="feige-spinner" /></view>
      <view v-else-if="walletError" class="v2-wallet__balance-error">{{ walletError }}</view>
      <view v-else class="v2-wallet__balance-empty">尚未开通钱包，首笔充值自动开户</view>
    </view>

    <!-- 充值：渠道未开通（503）时如实提示——绝不假装成功 -->
    <view class="v2-wallet__topup">
      <input v-model="topupYuan" class="v2-wallet__topup-input" type="digit" placeholder="充值金额（元）" />
      <button class="v2-wallet__topup-btn feige-press" :disabled="!topupYuan || topupBusy" @tap="submitTopUp">充值</button>
    </view>
    <text v-if="topupHint" class="v2-wallet__topup-hint" :class="{ 'v2-wallet__topup-hint--error': topupHintError }">{{ topupHint }}</text>

    <!-- 账单流水 -->
    <view class="v2-wallet__ledger">
      <text class="v2-wallet__ledger-title">账单</text>
      <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>正在加载账单…</text></view>
      <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadLedger" />
      <view v-else-if="state === 'empty'" class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-receipt-indigo v2-wallet__empty-glyph" /></view>
        <text class="feige-empty__title">暂无账单</text>
      </view>
      <template v-else>
        <view v-for="entry in ledger" :key="entry.entryId" class="v2-wallet__ledger-row">
          <view class="v2-wallet__ledger-main">
            <text class="v2-wallet__ledger-cat">{{ categoryLabel(entry.category) }}</text>
            <text class="v2-wallet__ledger-time">{{ formatDateTime(entry.occurredAt) }}</text>
          </view>
          <text class="v2-wallet__ledger-amount feige-num" :class="entry.direction === 'CREDIT' ? 'v2-wallet__ledger-amount--in' : 'v2-wallet__ledger-amount--out'">
            {{ entry.direction === 'CREDIT' ? '+' : '−' }}{{ formatMoney(entry.amountMinor, entry.currency) }}
          </text>
        </view>
        <view v-if="loadingMore" class="feige-more">正在加载更多…</view>
        <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
        <view v-else-if="exhausted" class="feige-more feige-more--end">已经到底了</view>
      </template>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 钱包页（2026-10-06）：余额 + 充值 + 账单流水。
 * 充值调 topUp——渠道未配置（503 CAPABILITY_NOT_CONFIGURED）时如实提示
 * "支付渠道未开通"（对应 Runbook：填入商户凭据后此入口即通）；成功后刷新余额与账单。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { getWallet, ledgerPager, topUp, type LedgerEntry, type WalletAccount } from '../../services/api/money'
import { errorTextOf, formatDateTime, formatMoney, parseYuanToMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const wallet = ref<WalletAccount | null>(null)
const walletLoading = ref(true)
const walletError = ref('')
const topupYuan = ref('')
const topupBusy = ref(false)
const topupHint = ref('')
const topupHintError = ref(false)

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const ledger = ref<LedgerEntry[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)
let pager: ReturnType<typeof ledgerPager> | null = null

const CATEGORY_LABELS: Record<string, string> = {
  TOP_UP: '充值', PAYMENT: '支付', REFUND: '退款', SETTLEMENT: '结算', WITHDRAWAL: '提现',
  TIP: '打赏', SCORE_REDEEM: '积分兑换', AI_USAGE: 'AI 用量', AI_REFUND: 'AI 退款', ADJUSTMENT: '调整',
}
function categoryLabel(category: string): string {
  return CATEGORY_LABELS[category] ?? category
}

async function loadWallet(): Promise<void> {
  walletLoading.value = true
  walletError.value = ''
  try {
    wallet.value = await getWallet()
  } catch (cause) {
    // 404 = 未开户（合法状态，展示引导文案）；其余错误如实展示
    wallet.value = null
    const httpStatus = (cause as { httpStatus?: number })?.httpStatus
    walletError.value = httpStatus === 404 ? '' : errorTextOf(cause)
  } finally {
    walletLoading.value = false
  }
}

async function loadLedger(): Promise<void> {
  state.value = 'loading'; moreError.value = ''; exhausted.value = false
  pager = ledgerPager({ limit: 20 })
  try {
    const page = await pager.next()
    ledger.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = ledger.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause); errorKind.value = describeKind(cause); state.value = 'error'
  }
}

function describeKind(cause: unknown): PageErrorKind {
  const message = errorTextOf(cause)
  if (message.includes('认证') || message.includes('登录')) return 'auth'
  return 'error'
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  loadingMore.value = true; moreError.value = ''
  try {
    const page = await pager.next()
    if (!page) return
    ledger.value = [...ledger.value, ...page.items]
    exhausted.value = !page.hasMore
  } catch (cause) {
    moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

async function submitTopUp(): Promise<void> {
  if (topupBusy.value) return
  const amountMinor = parseYuanToMinor(topupYuan.value)
  if (amountMinor === null) {
    // 不静默 return：格式不合要让用户当场看见为什么没发请求
    topupHint.value = '金额格式不对：最多两位小数，且必须大于 0'
    topupHintError.value = true
    return
  }
  topupBusy.value = true; topupHint.value = ''; topupHintError.value = false
  try {
    const result = await topUp({
      amountMinor,
      currency: 'CNY',
      channel: 'WECHAT',
    }, { skipRetry: true })
    topupHint.value = `已创建充值单（${formatMoney(result.amountMinor, result.currency)}），请完成支付`
    topupYuan.value = ''
    await Promise.all([loadWallet(), loadLedger()])
  } catch (cause) {
    const message = errorTextOf(cause, '充值失败，请稍后重试')
    topupHint.value = message.includes('tenant-merchants') || message.includes('商户号')
      ? '支付渠道未开通：需先完成微信商户配置'
      : message
    topupHintError.value = true
  } finally {
    topupBusy.value = false
  }
}

function goBack(): void {
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/profile/index' }))
}

useReachBottom(() => { void loadMore() })

onMounted(() => {
  void loadWallet()
  void loadLedger()
})
</script>

<style lang="scss">
.v2-wallet { padding-bottom: calc(env(safe-area-inset-bottom, 0px) + 60rpx); }
.v2-wallet__topbar {
  position: sticky; top: 0; z-index: 20;
  display: flex; align-items: center; gap: 20rpx;
  padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 32rpx 20rpx;
  background: var(--feige-bg); border-bottom: 1rpx solid var(--feige-border);
}
.v2-wallet__back { display: flex; padding: 8rpx; }
.v2-wallet__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-wallet__title { font-size: 36rpx; font-weight: 700; color: var(--feige-text); }
/* 余额块：Threads 单色口径——中性底 + 令牌文字色，去品牌渐变/白字硬编码 */
.v2-wallet__balance {
  margin: 24rpx 32rpx; padding: 36rpx;
  background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg);
}
.v2-wallet__amount-row { display: flex; gap: 48rpx; }
.v2-wallet__amount { display: flex; flex-direction: column; gap: 4rpx; }
.v2-wallet__amount-value { font-size: 34rpx; font-weight: 700; color: var(--feige-text); }
.v2-wallet__amount-label { font-size: 22rpx; color: var(--feige-text-secondary); }
.v2-wallet__balance-error, .v2-wallet__balance-empty { color: var(--feige-text-secondary); font-size: 26rpx; }
.v2-wallet__topup { display: flex; gap: 16rpx; margin: 0 32rpx; }
.v2-wallet__topup-input {
  flex: 1; height: 76rpx; padding: 0 24rpx;
  background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg);
  font-size: 28rpx; color: var(--feige-text);
}
.v2-wallet__topup-btn {
  width: 160rpx; height: 76rpx; line-height: 76rpx; padding: 0;
  background: var(--feige-text); color: var(--feige-bg); border: 0;
  border-radius: var(--feige-radius-lg); font-size: 28rpx; font-weight: 600;
  &::after { border: 0; }
  &[disabled] { opacity: 0.45; }
}
.v2-wallet__topup-hint { display: block; margin: 12rpx 32rpx 0; font-size: 24rpx; color: var(--feige-text-secondary); }
.v2-wallet__topup-hint--error { color: var(--feige-danger); }
.v2-wallet__ledger { margin: 24rpx 32rpx 0; }
.v2-wallet__ledger-title { display: block; font-size: 28rpx; font-weight: 700; color: var(--feige-text); margin-bottom: 8rpx; }
.v2-wallet__ledger-row {
  display: flex; align-items: center; justify-content: space-between;
  padding: 24rpx 0; border-bottom: 1rpx solid var(--feige-border);
}
.v2-wallet__ledger-main { display: flex; flex-direction: column; gap: 4rpx; }
.v2-wallet__ledger-cat { font-size: 28rpx; color: var(--feige-text); }
.v2-wallet__ledger-time { font-size: 22rpx; color: var(--feige-text-tertiary); }
.v2-wallet__ledger-amount { font-size: 28rpx; font-weight: 600; }
.v2-wallet__ledger-amount--in { color: var(--feige-success); }
.v2-wallet__ledger-amount--out { color: var(--feige-text); }
.v2-wallet__empty-glyph { width: 72rpx; height: 72rpx; }
</style>
