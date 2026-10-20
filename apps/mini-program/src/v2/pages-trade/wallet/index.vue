<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-wallet feige-page">
    <!-- ═══════════════════════════════════════════════════════════
         顶部壳（低代码可配区 / top shell slot）：顶栏 + 余额卡
         —— 返回/标题 + 可用余额大号展示；后续低代码化可整体替换
         ═══════════════════════════════════════════════════════════ -->
    <!-- Threads 顶栏三段式：返回 | 居中标题 | 占位 -->
    <view class="v2-wallet__topbar">
      <view class="v2-wallet__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-wallet__back-icon" /></view>
      <text class="v2-wallet__title">{{ t('mini.wallet.title') }}</text>
      <view class="v2-wallet__topbar-spacer" />
    </view>

    <!-- 余额头：未开户（404）是合法状态——首笔充值时自动开户；可用余额大号突出 -->
    <view class="v2-wallet__balance">
      <template v-if="wallet">
        <text class="v2-wallet__balance-label">{{ t('mini.wallet.available') }}</text>
        <text class="v2-wallet__balance-value feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
        <view class="v2-wallet__amount-row">
          <view class="v2-wallet__amount"><text class="v2-wallet__amount-value feige-num">{{ formatMoney(wallet.frozenAmountMinor, wallet.currency) }}</text><text class="v2-wallet__amount-label">{{ t('mini.wallet.frozen') }}</text></view>
        </view>
      </template>
      <view v-else-if="walletLoading" class="feige-phase"><view class="feige-spinner" /></view>
      <view v-else-if="walletError" class="v2-wallet__balance-error">{{ walletError }}</view>
      <view v-else class="v2-wallet__balance-empty">{{ t('mini.wallet.notOpened') }}</view>
    </view>
    <!-- ═══════════════════════════════════════════════════════════
         顶部壳 end
         ═══════════════════════════════════════════════════════════ -->

    <!-- ═══════════════════════════════════════════════════════════
         底部壳（低代码可配区 / bottom shell slot）：充值 CTA
         —— 金额输入 + 充值按钮 + 提示；当前内联在余额卡下方，
            低态可重定位为底部固定按钮（DOM 位置暂不移动，保持现有样式）
         ═══════════════════════════════════════════════════════════ -->
    <!-- 充值：渠道未开通（503）时如实提示——绝不假装成功；大胶囊 CTA -->
    <view class="v2-wallet__topup">
      <input v-model="topupYuan" class="v2-wallet__topup-input" type="digit" :placeholder="t('mini.wallet.topupPlaceholder')" />
      <button class="v2-wallet__topup-btn feige-press" :disabled="!topupYuan || topupBusy" @tap="submitTopUp">{{ t('mini.wallet.topupCta') }}</button>
    </view>
    <text v-if="topupHint" class="v2-wallet__topup-hint" :class="{ 'v2-wallet__topup-hint--error': topupHintError }">{{ topupHint }}</text>
    <!-- ═══════════════════════════════════════════════════════════
         底部壳 end
         ═══════════════════════════════════════════════════════════ -->

    <!-- ═══════════════════════════════════════════════════════════
         业务芯（硬编码 / business core）：账单流水列表 —— 保持不动
         ═══════════════════════════════════════════════════════════ -->
    <!-- 账单流水 -->
    <view class="v2-wallet__ledger">
      <text class="v2-wallet__ledger-title">{{ t('mini.wallet.ledgerTitle') }}</text>
      <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.wallet.ledgerLoading') }}</text></view>
      <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadLedger" />
      <view v-else-if="state === 'empty'" class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-receipt-indigo v2-wallet__empty-glyph" /></view>
        <text class="feige-empty__title">{{ t('mini.wallet.ledgerEmpty') }}</text>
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
        <view v-if="loadingMore" class="feige-more">{{ t('mini.wallet.loadingMore') }}</view>
        <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.wallet.retrySuffix') }}</view>
        <view v-else-if="exhausted" class="feige-more feige-more--end">{{ t('mini.wallet.exhausted') }}</view>
      </template>
    </view>
    <!-- ═══════════════════════════════════════════════════════════
         业务芯 end
         ═══════════════════════════════════════════════════════════ -->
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
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const isH5 = process.env.TARO_ENV === 'h5'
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

/** 账单分类 → i18n 键（未登记分类原样展示，不替服务端编分类）。 */
const CATEGORY_KEY: Record<string, string> = {
  TOP_UP: 'mini.wallet.category.TOP_UP',
  PAYMENT: 'mini.wallet.category.PAYMENT',
  REFUND: 'mini.wallet.category.REFUND',
  SETTLEMENT: 'mini.wallet.category.SETTLEMENT',
  WITHDRAWAL: 'mini.wallet.category.WITHDRAWAL',
  TIP: 'mini.wallet.category.TIP',
  SCORE_REDEEM: 'mini.wallet.category.SCORE_REDEEM',
  AI_USAGE: 'mini.wallet.category.AI_USAGE',
  AI_REFUND: 'mini.wallet.category.AI_REFUND',
  ADJUSTMENT: 'mini.wallet.category.ADJUSTMENT',
}
function categoryLabel(category: string): string {
  const key = CATEGORY_KEY[category]
  return key ? t(key) : category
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
  if (message.includes(t('mini.tpl.verification')) || message.includes(t('mini.common.signIn'))) return 'auth'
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
    moreError.value = errorTextOf(cause, t('mini.wallet.error.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

async function submitTopUp(): Promise<void> {
  if (topupBusy.value) return
  const amountMinor = parseYuanToMinor(topupYuan.value)
  if (amountMinor === null) {
    // 不静默 return：格式不合要让用户当场看见为什么没发请求
    topupHint.value = t('mini.wallet.hint.badAmount')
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
    const cashier = cashierParamsOf(result.gatewayParams)
    // H5 没有可用的收银台：不伪造调起，如实提示意图已创建，余额以服务端回调为准
    if (cashier && !isH5) {
      try {
        await Taro.requestPayment(cashier)
        topupHint.value = t('mini.wallet.hint.topupSuccess', { amount: formatMoney(result.amountMinor, result.currency) })
        topupYuan.value = ''
      } catch (payCause) {
        const reason = payCause instanceof Error && payCause.message ? payCause.message : t('mini.wallet.hint.payCancelled')
        topupHint.value = t('mini.wallet.hint.payUnfinished', { reason })
        topupHintError.value = true
      }
    } else {
      topupHint.value = t('mini.wallet.hint.topupCreated', { amount: formatMoney(result.amountMinor, result.currency) })
      topupYuan.value = ''
    }
    await Promise.all([loadWallet(), loadLedger()])
  } catch (cause) {
    const message = errorTextOf(cause, t('mini.wallet.error.topupFailed'))
    topupHint.value = message.includes('tenant-merchants') || message.includes(t('mini.tpl.merchant-no'))
      ? t('mini.wallet.hint.channelNotOpen')
      : message
    topupHintError.value = true
  } finally {
    topupBusy.value = false
  }
}

/**
 * 收银台参数装配：契约 gatewayParams 是字符串键值对；微信五要素齐备才调起，
 * 缺任何一项都不伪造调起（与二手订单支付同口径）。
 */
function cashierParamsOf(params: Record<string, string> | undefined): {
  timeStamp: string; nonceStr: string; package: string
  signType: 'MD5' | 'HMAC-SHA256' | 'RSA'; paySign: string
} | null {
  if (!params?.timeStamp || !params.nonceStr || !params.package || !params.paySign) return null
  const signType = params.signType
  if (signType !== 'MD5' && signType !== 'HMAC-SHA256' && signType !== 'RSA') return null
  return { timeStamp: params.timeStamp, nonceStr: params.nonceStr, package: params.package, signType, paySign: params.paySign }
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
/* Threads 白：左右边距 28rpx，底部留安全区 */
.v2-wallet {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx);
  box-sizing: border-box;
}

/* ── Threads 顶栏三段式：返回 | 居中标题 | 占位 ── */
.v2-wallet__topbar {
  position: sticky; top: 0; z-index: 20;
  display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 0 12rpx;
  background: var(--feige-bg);
}
.v2-wallet__back { display: flex; padding: 8rpx; }
.v2-wallet__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-wallet__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-wallet__topbar-spacer { flex-shrink: 0; width: 56rpx; height: 1rpx; }

/* 余额卡：浅灰底通栏，可用余额大号突出，无渐变无阴影 */
.v2-wallet__balance {
  margin-top: 16rpx; padding: 40rpx 36rpx;
  background: var(--feige-surface-muted);
  border-radius: var(--feige-radius-lg);
  display: flex; flex-direction: column; gap: 8rpx;
}
.v2-wallet__balance-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-wallet__balance-value {
  font-size: calc(88rpx * var(--feige-font-scale, 1)); font-weight: 700; line-height: 1.1;
  color: var(--feige-text); letter-spacing: -1rpx;
}
.v2-wallet__amount-row { display: flex; gap: 48rpx; margin-top: 12rpx; }
.v2-wallet__amount { display: flex; flex-direction: column; gap: 4rpx; }
.v2-wallet__amount-value { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-secondary); }
.v2-wallet__amount-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wallet__balance-error, .v2-wallet__balance-empty { color: var(--feige-text-secondary); font-size: calc(26rpx * var(--feige-font-scale, 1)); }

/* 充值行：输入框柔底圆角，按钮 CTA 蓝大胶囊 */
.v2-wallet__topup { display: flex; align-items: center; gap: 16rpx; margin-top: 28rpx; }
.v2-wallet__topup-input {
  flex: 1; height: 84rpx; padding: 0 28rpx;
  background: var(--feige-surface-muted); border: 0; border-radius: var(--feige-radius-full);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); box-sizing: border-box;
  &::placeholder { color: var(--feige-text-tertiary); }
}
.v2-wallet__topup-btn {
  flex-shrink: 0; width: 180rpx; height: 84rpx; line-height: 84rpx; padding: 0;
  background: var(--feige-cta); color: #ffffff; border: 0;
  border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
}
.v2-wallet__topup-hint { display: block; margin: 14rpx 8rpx 0; font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wallet__topup-hint--error { color: var(--feige-danger); }

/* 账单：通栏列表，发丝线分隔，无卡片容器无阴影 */
.v2-wallet__ledger { margin-top: 28rpx; }
.v2-wallet__ledger-title { display: block; font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); margin-bottom: 4rpx; }
.v2-wallet__ledger-row {
  display: flex; align-items: center; justify-content: space-between;
  padding: 26rpx 0; border-bottom: 1rpx solid var(--feige-hairline);
}
.v2-wallet__ledger-main { display: flex; flex-direction: column; gap: 6rpx; }
.v2-wallet__ledger-cat { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 600; }
.v2-wallet__ledger-time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wallet__ledger-amount { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-wallet__ledger-amount--in { color: var(--feige-success); }
.v2-wallet__ledger-amount--out { color: var(--feige-text); }
.v2-wallet__empty-glyph { width: 72rpx; height: 72rpx; }
</style>
