<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-pay-detail feige-page">
    <FeigeTopbar :title="t('mini.payments.detailTitle')" fallback="/v2/pages-trade/payments/index" />

    <feige-loading v-if="state === 'loading'" :text="t('mini.payments.loading')" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <template v-else-if="payment">
      <view class="v2-pay-detail__card">
        <text class="v2-pay-detail__amount feige-num">{{ formatMoney(payment.amountMinor, payment.currency) }}</text>
        <text class="v2-pay-detail__status">{{ statusLabel(payment.status) }}</text>
        <view class="v2-pay-detail__rows">
          <view class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.bizLabel') }}</text><text class="v2-pay-detail__value">{{ bizLabel(payment.bizType) }}</text></view>
          <view class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.channelLabel') }}</text><text class="v2-pay-detail__value">{{ channelLabel(payment.channel) }}</text></view>
          <view class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.createdAt') }}</text><text class="v2-pay-detail__value">{{ formatDateTime(payment.createdAt) }}</text></view>
          <view v-if="payment.paidAt" class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.paidAt') }}</text><text class="v2-pay-detail__value">{{ formatDateTime(payment.paidAt) }}</text></view>
          <view v-if="payment.refundedAmountMinor" class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.refundedLabel') }}</text><text class="v2-pay-detail__value">{{ formatMoney(payment.refundedAmountMinor, payment.currency) }}</text></view>
        </view>
      </view>

      <view v-if="refund" class="v2-pay-detail__card">
        <view class="v2-pay-detail__card-head">
          <text class="v2-pay-detail__section">{{ t('mini.payments.refundTitle') }}</text>
          <text class="v2-pay-detail__status">{{ refundStatusLabel(refund.status) }}</text>
        </view>
        <view class="v2-pay-detail__rows">
          <view class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.refundAmount') }}</text><text class="v2-pay-detail__value">{{ formatMoney(refund.refundAmountMinor, refund.currency) }}</text></view>
          <view v-if="refund.reason" class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.refundReason') }}</text><text class="v2-pay-detail__value">{{ refund.reason }}</text></view>
          <view class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.refundCreatedAt') }}</text><text class="v2-pay-detail__value">{{ formatDateTime(refund.createdAt) }}</text></view>
          <view v-if="refund.settledAt" class="v2-pay-detail__row"><text class="v2-pay-detail__key">{{ t('mini.payments.refundSettledAt') }}</text><text class="v2-pay-detail__value">{{ formatDateTime(refund.settledAt) }}</text></view>
        </view>
        <!-- 刷新失败必须在这一张卡里说清楚：此前只在"申请退款"卡里渲染 refundError，
             一旦已有退款单就整块隐藏，用户点刷新失败后页面毫无反应（2026-11-12 补测发现）。 -->
        <text v-if="refundError" class="v2-pay-detail__error">{{ refundError }}</text>
        <button class="v2-pay-detail__secondary feige-press" :disabled="refundBusy" @tap="refreshRefund">
          {{ refundBusy ? t('mini.common.loading') : t('mini.payments.refreshRefund') }}
        </button>
      </view>

      <view v-if="!refund && canRefund" class="v2-pay-detail__card">
        <text class="v2-pay-detail__section">{{ t('mini.payments.applyTitle') }}</text>
        <text class="v2-pay-detail__hint">{{ t('mini.payments.applyHint') }}</text>
        <view class="v2-pay-detail__field">
          <text class="v2-pay-detail__label">{{ t('mini.payments.amountLabel') }}</text>
          <input v-model="amountYuan" placeholder-class="feige-ph" cursor-spacing="20" class="v2-pay-detail__input" type="digit" :placeholder="t('mini.payments.amountPlaceholder')" :disabled="refundBusy" />
        </view>
        <view class="v2-pay-detail__field">
          <text class="v2-pay-detail__label">{{ t('mini.payments.reasonLabel') }}</text>
          <input v-model="reason" placeholder-class="feige-ph" cursor-spacing="20" class="v2-pay-detail__input" maxlength="500" :placeholder="t('mini.payments.reasonPlaceholder')" :disabled="refundBusy" />
        </view>
        <text v-if="refundError" class="v2-pay-detail__error">{{ refundError }}</text>
        <button class="v2-pay-detail__primary feige-press" :disabled="refundBusy" @tap="submitRefund">
          {{ refundBusy ? t('mini.common.submitting') : t('mini.payments.applyCta') }}
        </button>
      </view>

      <text v-if="!refund && !canRefund" class="v2-pay-detail__hint">{{ t('mini.payments.notRefundable') }}</text>
      <text v-if="refundError && !refund && !canRefund" class="v2-pay-detail__error">{{ refundError }}</text>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { getLatestRefund, getPayment, getRefund, refundPayment, type PaymentOrder, type RefundOrder } from '../../services/api/money'
import { describePageError, errorTextOf, formatDateTime, formatMoney, parseYuanToMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * 支付/退款详情（2026-11-09）：`getPayment` / `refundPayment` / `getRefund` 的页面出口。
 *
 * <p>退款入口只对**非担保型**支付开放（钱包充值）。二手/跑腿/活动的资金在担保户，
 * 服务端对它们调本端点会 409——页面不给出必败按钮，改为引导去对应交易页处理。
 */
const { t } = useMiniI18n()
usePageTitle('mini.payments.detailTitle')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const params = Taro.getCurrentInstance().router?.params ?? {}
const paymentId = String(params.id ?? '')

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const payment = ref<PaymentOrder | null>(null)
const refund = ref<RefundOrder | null>(null)
const refundBusy = ref(false)
const refundError = ref('')
const amountYuan = ref('')
const reason = ref('')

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
  get SUCCEEDED() { return t('mini.payments.status.succeeded') },
  get PAYING() { return t('mini.payments.status.paying') },
  get FAILED() { return t('mini.payments.status.failed') },
  get CLOSED() { return t('mini.payments.status.closed') },
  get REFUNDED() { return t('mini.payments.status.refunded') },
  get PARTIAL_REFUNDED() { return t('mini.payments.status.partialRefunded') },
}
const REFUND_LABELS: Record<string, string> = {
  get REQUESTED() { return t('mini.payments.refundStatus.requested') },
  get PROCESSING() { return t('mini.payments.refundStatus.processing') },
  get SUCCEEDED() { return t('mini.payments.refundStatus.succeeded') },
  get FAILED() { return t('mini.payments.refundStatus.failed') },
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
function refundStatusLabel(value: string): string { return REFUND_LABELS[value] ?? value }

const remainingMinor = computed(() => {
  const p = payment.value
  if (!p) return 0
  return Math.max(0, (p.paidAmountMinor ?? p.amountMinor) - (p.refundedAmountMinor ?? 0))
})

const canRefund = computed(() => {
  const p = payment.value
  if (!p || remainingMinor.value <= 0) return false
  if (p.bizType !== 'WALLET_TOP_UP') return false
  return p.status === 'SUCCEEDED' || p.status === 'PARTIAL_REFUNDED'
})

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  refundError.value = ''
  refund.value = null
  if (!paymentId) {
    state.value = 'error'
    errorKind.value = 'missing'
    errorText.value = t('mini.payments.missingId')
    return
  }
  try {
    payment.value = await getPayment(paymentId)
    amountYuan.value = (remainingMinor.value / 100).toFixed(2)
    state.value = 'success'
    try {
      refund.value = await getLatestRefund(paymentId)
    } catch (cause) {
      refundError.value = errorTextOf(cause, t('mini.payments.refundLoadFailed'))
    }
  } catch (cause) {
    state.value = 'error'
    // 走 describePageError 而不是手写 'error'：否则单号不存在（404）会掉进通用错误页，
    // 带着一个点了必然再失败一次的「重新加载」，还把服务端 message（含请求路径）印在页面上。
    const info = describePageError(cause, t('mini.payments.loadFailed'))
    errorKind.value = info.kind
    errorText.value = info.text
  }
}

async function submitRefund(): Promise<void> {
  if (refundBusy.value || !payment.value) return
  refundError.value = ''
  const minor = parseYuanToMinor(amountYuan.value)
  if (minor === null || minor <= 0) {
    refundError.value = t('mini.payments.amountInvalid')
    return
  }
  if (minor > remainingMinor.value) {
    refundError.value = t('mini.payments.amountTooLarge')
    return
  }
  const trimmed = reason.value.trim()
  if (trimmed.length < 2 || trimmed.length > 500) {
    refundError.value = t('mini.payments.reasonInvalid')
    return
  }
  refundBusy.value = true
  try {
    refund.value = await refundPayment(payment.value.id, {
      refundAmountMinor: minor,
      currency: payment.value.currency,
      reason: trimmed,
    })
    await load()
  } catch (cause) {
    refundError.value = errorTextOf(cause, t('mini.payments.applyFailed'))
  } finally {
    refundBusy.value = false
  }
}

async function refreshRefund(): Promise<void> {
  if (!refund.value || refundBusy.value) return
  refundBusy.value = true
  try {
    refund.value = await getRefund(refund.value.id)
    await load()
  } catch (cause) {
    refundError.value = errorTextOf(cause, t('mini.payments.refundLoadFailed'))
  } finally {
    refundBusy.value = false
  }
}

void load()
</script>

<style lang="scss">
.v2-pay-detail {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 0 28rpx 80rpx;
  box-sizing: border-box;
}
/* 页头统一走 FeigeTopbar；页面留白对齐 28rpx（此前 24rpx，全站实测 28rpx = 361 宽）。
   卡片形制（7.补.85）：`--feige-card-border-width` 是 0rpx、卡底与页面底同色，
   浅色下这张卡等于不存在边界，只剩金额和几行字浮在白上；跟同目录 course / board
   的 1PX border-strong 不是一套。统一到 surface + 1PX border-strong + radius-md + card-pad。 */
.v2-pay-detail__card {
  margin-bottom: 18rpx; padding: var(--feige-card-pad-lg);
  border: 1PX solid var(--feige-border-strong);
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface);
  display: flex; flex-direction: column; gap: 12rpx;
}
.v2-pay-detail__amount { font-size: calc(44rpx * var(--feige-font-scale, 1)); font-weight: 700; }
/* 状态跟着金额走，但不能再抢金额的权重：原来用 --feige-cta（纯黑）+ 600，
   和 ¥199.00 一样是"黑粗字"，读起来像第二个标题（详见 7.补.85 实拍）。 */
.v2-pay-detail__status { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-weight: 600; }
.v2-pay-detail__rows { display: flex; flex-direction: column; }
.v2-pay-detail__row {
  display: flex; align-items: flex-start; justify-content: space-between; gap: 24rpx;
  padding: 14rpx 0;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-pay-detail__key { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-pay-detail__value { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); text-align: right; flex: 1; }
.v2-pay-detail__section { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-pay-detail__card-head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.v2-pay-detail__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
.v2-pay-detail__field { display: flex; flex-direction: column; gap: 8rpx; }
.v2-pay-detail__label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
.v2-pay-detail__input {
  height: 80rpx; padding: 0 20rpx; box-sizing: border-box;
  background: var(--feige-input-bg);
  border: var(--feige-input-border-width) solid var(--feige-input-border-color);
  border-radius: var(--feige-input-radius);
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
}
.v2-pay-detail__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
.v2-pay-detail__primary,
.v2-pay-detail__secondary {
  height: 84rpx; line-height: 84rpx; border: 0; border-radius: var(--feige-btn-radius);
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
  &::after { border: 0; }
  &[disabled] { opacity: 0.45; }
}
.v2-pay-detail__primary { background: var(--feige-btn-bg); color: var(--feige-btn-text); }
.v2-pay-detail__secondary { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
</style>
