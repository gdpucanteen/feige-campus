<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- 整页低代码宿主：wallet-lowcode 已发布 → 渲染整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="wallet-lowcode">
  <view class="v2-wallet feige-page">
    <!-- ═══════════════════════════════════════════════════════════
         顶部壳（低代码可配区 / top shell slot）：顶栏 + 余额卡
         —— 返回/标题 + 可用余额大号展示；后续低代码化可整体替换
         ═══════════════════════════════════════════════════════════ -->
    <!-- 公共页头（FeigeTopbar）：全站同一套 88rpx/32rpx/64rpx 口径，返回走外壳 routeStack -->
    <LowcodeShell page-key="wallet-shell" />
    <FeigeTopbar :title="t('mini.wallet.title')" />

    <!-- 余额头：未开户（404）是合法状态——首笔充值时自动开户；可用余额大号突出 -->
    <view class="v2-wallet__balance">
      <template v-if="wallet">
        <text class="v2-wallet__balance-label">{{ t('mini.wallet.available') }}</text>
        <text class="v2-wallet__balance-value feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
        <view class="v2-wallet__amount-row">
          <view class="v2-wallet__amount"><text class="v2-wallet__amount-value feige-num">{{ formatMoney(wallet.frozenAmountMinor, wallet.currency) }}</text><text class="v2-wallet__amount-label">{{ t('mini.wallet.frozen') }}</text></view>
          <view v-if="wallet.afterSaleHoldMinor" class="v2-wallet__amount"><text class="v2-wallet__amount-value feige-num">{{ formatMoney(wallet.afterSaleHoldMinor, wallet.currency) }}</text><text class="v2-wallet__amount-label">{{ t('mini.wallet.afterSaleHold') }}</text></view>
        </view>
        <text v-if="wallet.afterSaleHoldMinor" class="v2-wallet__balance-note">{{ t('mini.wallet.afterSaleHoldNote') }}</text>
      </template>
      <feige-loading v-else-if="walletLoading" text="" />
      <view v-else-if="walletError" class="v2-wallet__balance-error">{{ walletError }}</view>
      <view v-else class="v2-wallet__balance-empty">{{ t('mini.wallet.notOpened') }}</view>
    </view>
    <!-- 提现/记录入口：区别于充值 CTA 的次级操作。D1（首发关闭）：
         capability=false 时隐藏提现入口，只保留记录查看；文案说明暂不可用，不做出必 503 的假入口。 -->
    <view class="v2-wallet__actions">
      <view v-if="withdrawState === 'enabled'" class="v2-wallet__action feige-press" @tap="goWithdraw">
        <view class="feige-i feige-i-wallet-gray v2-wallet__action-icon" />
        <text class="v2-wallet__action-label">{{ t('mini.wallet.withdrawCta') }}</text>
      </view>
      <view class="v2-wallet__action feige-press" @tap="goWithdrawals">
        <view class="feige-i feige-i-receipt-gray v2-wallet__action-icon" />
        <text class="v2-wallet__action-label">{{ t('mini.wallet.recordsCta') }}</text>
      </view>
      <view class="v2-wallet__action feige-press" @tap="goPayments">
        <view class="feige-i feige-i-receipt-gray v2-wallet__action-icon" />
        <text class="v2-wallet__action-label">{{ t('mini.wallet.paymentsCta') }}</text>
      </view>
    </view>
    <text v-if="withdrawState === 'disabled'" class="v2-wallet__action-note">{{ withdrawNotice }}</text>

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
      <view class="v2-wallet__topup-field">
        <input v-model="topupYuan" class="v2-wallet__topup-input" type="digit" :placeholder="t('mini.wallet.topupPlaceholder')" />
      </view>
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
      <!-- 分类筛选：仅暴露服务端可下推的类别（充值/消费/退款/其他）；提现/打赏等在分录上落 SETTLEMENT/REVERSAL，服务端刻意 503，不做成可点标签 -->
      <scroll-view scroll-x class="v2-wallet__filters" :show-scrollbar="false">
        <view class="v2-wallet__filter-row">
          <view
            v-for="opt in categoryOptions"
            :key="opt.value || 'all'"
            class="v2-wallet__filter"
            :class="{ 'v2-wallet__filter--active': categoryFilter === opt.value }"
            @tap="onCategoryChange(opt.value)"
          >{{ opt.label }}</view>
        </view>
      </scroll-view>
      <!-- 时间范围：近7天/近30天/全部（前端按 occurredAt 过滤已加载流水） -->
      <view class="v2-wallet__range-row">
        <view
          v-for="opt in rangeOptions"
          :key="opt.value"
          class="v2-wallet__range"
          :class="{ 'v2-wallet__range--active': rangeFilter === opt.value }"
          @tap="onRangeChange(opt.value)"
        >{{ opt.label }}</view>
      </view>
      <feige-loading v-if="state === 'loading'" :text="t('mini.wallet.ledgerLoading')" />
      <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadLedger" />
      <FeigeEmpty
        v-else-if="state === 'empty'"
        icon="feige-i-receipt-indigo"
        :title="t('mini.wallet.ledgerEmpty')"
      />
      <template v-else>
        <view v-for="entry in displayedLedger" :key="entry.entryId" class="v2-wallet__ledger-row">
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
  </LowcodeShell>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 钱包页（2026-10-06）：余额 + 充值 + 账单流水。
 * 充值调 topUp——渠道未配置（503 CAPABILITY_NOT_CONFIGURED）时如实提示
 * "支付渠道未开通"（对应 Runbook：填入商户凭据后此入口即通）；成功后刷新余额与账单。
 */
import { computed, onMounted, ref } from 'vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { getWallet, getWithdrawalCapability, ledgerPager, topUp, type LedgerEntry, type WalletAccount } from '../../services/api/money'
import { runPaymentFlow } from '../../payments/payment-flow'
import { errorTextOf, formatDateTime, formatMoney, parseYuanToMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

const { t } = useMiniI18n()
usePageTitle('mini.wallet.title')

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const isH5 = process.env.TARO_ENV === 'h5'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const wallet = ref<WalletAccount | null>(null)
const walletLoading = ref(true)
const walletError = ref('')
const topupYuan = ref('')
const withdrawState = ref<'loading' | 'enabled' | 'disabled'>('loading')
const withdrawNotice = ref('')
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

// 账单筛选：分类只暴露服务端可下推的类别（其余在分录上落 SETTLEMENT/REVERSAL，服务端刻意 503）
const categoryFilter = ref<'' | 'TOP_UP' | 'PAYMENT' | 'REFUND' | 'ADJUSTMENT'>('')
const rangeFilter = ref<'' | '7d' | '30d'>('')
const categoryOptions = computed(() => [
  { value: '' as const, label: t('mini.wallet.filter.all') },
  { value: 'TOP_UP' as const, label: t('mini.wallet.category.TOP_UP') },
  { value: 'PAYMENT' as const, label: t('mini.wallet.category.PAYMENT') },
  { value: 'REFUND' as const, label: t('mini.wallet.category.REFUND') },
  { value: 'ADJUSTMENT' as const, label: t('mini.wallet.category.ADJUSTMENT') },
])
const rangeOptions = computed(() => [
  { value: '' as const, label: t('mini.wallet.range.all') },
  { value: '7d' as const, label: t('mini.wallet.range.7d') },
  { value: '30d' as const, label: t('mini.wallet.range.30d') },
])

/** 时间窗口前端过滤：流水按时间倒序，隐藏早于窗口起点的条目。 */
const RANGE_MS: Record<string, number> = { '7d': 7 * 86_400_000, '30d': 30 * 86_400_000 }
const displayedLedger = computed(() => {
  const cutoff = rangeFilter.value ? Date.now() - RANGE_MS[rangeFilter.value] : null
  if (cutoff === null) return ledger.value
  return ledger.value.filter((entry) => {
    const at = Date.parse(entry.occurredAt)
    return Number.isFinite(at) && at >= cutoff
  })
})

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
  pager = ledgerPager({ limit: 20, ...(categoryFilter.value ? { category: categoryFilter.value } : {}) })
  try {
    const page = await pager.next()
    ledger.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = ledger.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause); errorKind.value = describeKind(cause); state.value = 'error'
  }
}

function onCategoryChange(value: '' | 'TOP_UP' | 'PAYMENT' | 'REFUND' | 'ADJUSTMENT'): void {
  if (categoryFilter.value === value) return
  categoryFilter.value = value
  void loadLedger()
}

function onRangeChange(value: '' | '7d' | '30d'): void {
  rangeFilter.value = value
}

async function loadWithdrawCapability(): Promise<void> {
  try {
    const capability = await getWithdrawalCapability({ skipCache: true })
    if (capability.enabled) {
      withdrawState.value = 'enabled'
      withdrawNotice.value = ''
    } else {
      withdrawState.value = 'disabled'
      withdrawNotice.value = t('mini.withdraw.error.channelNotOpen')
    }
  } catch {
    // 能力探测失败也按未开通处理：宁可前置禁用，不让用户填完才 503。
    withdrawState.value = 'disabled'
    withdrawNotice.value = t('mini.withdraw.error.channelNotOpen')
  }
}

function goWithdraw(): void {
  if (withdrawState.value !== 'enabled') return
  Taro.navigateTo({ url: '/v2/pages-trade/wallet-withdraw/index' }).catch(() => undefined)
}

function goWithdrawals(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/withdrawals/index' }).catch(() => undefined)
}

function goPayments(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/payments/index' }).catch(() => undefined)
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
    const flow = await runPaymentFlow({
      // 同一金额复用同一张支付单：重复点击不再新建意图，避免钱包侧多张并存的支付单。
      bizKey: `wallet-top-up:${amountMinor}`,
      h5: isH5,
      createIntent: async () => {
        const result = await topUp({
          amountMinor,
          currency: 'CNY',
          channel: 'WECHAT',
        }, { skipRetry: true })
        return { paymentId: result.paymentId, status: result.state, gatewayParams: result.gatewayParams }
      },
    })
    if (flow.outcome === 'paid') {
      topupHint.value = t('mini.wallet.hint.topupSuccess', { amount: formatMoney(amountMinor, 'CNY') })
      topupYuan.value = ''
    } else if (flow.outcome === 'cancelled') {
      topupHint.value = t('mini.wallet.hint.payUnfinished', {
        reason: flow.reason && flow.reason !== 'cancelled' ? flow.reason : t('mini.wallet.hint.payCancelled'),
      })
      topupHintError.value = true
    } else if (flow.outcome === 'pending') {
      // 已轮询到超时仍没有收银台结果：绝不说“充值成功”，只说“已发起、以服务端为准”。
      topupHint.value = t('mini.tpl.payment-invoked-check-the-server-order-status-fo')
    } else {
      topupHint.value = t('mini.wallet.hint.topupCreated', { amount: formatMoney(amountMinor, 'CNY') })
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

useReachBottom(() => { void loadMore() })

onMounted(() => {
  void loadWallet()
  void loadLedger()
  void loadWithdrawCapability()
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
/* 顶栏改走公共 FeigeTopbar（样式见 pages/shared/FeigeTopbar.vue） */

/* 余额卡：浅灰底通栏，可用余额大号突出，无渐变无阴影 */
.v2-wallet__balance {
  margin-top: 16rpx; padding: 40rpx 36rpx;
  background: var(--feige-surface-muted);
  border-radius: var(--feige-radius-lg);
  display: flex; flex-direction: column; gap: 8rpx;
  /* 预留加载/已开户等高：避免 .feige-phase 120rpx 上下撑高后数据到达时卡片塌缩 */
  min-height: 280rpx; justify-content: center;
  box-sizing: border-box;
}
/* 卡内加载态复用全局 .feige-phase（自带 120rpx 上下 padding），在余额卡里收紧成居中 spinner */
.v2-wallet__balance .feige-phase { padding: 0; }
.v2-wallet__balance-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-wallet__balance-value {
  font-size: calc(88rpx * var(--feige-font-scale, 1)); font-weight: 700; line-height: 1.1;
  color: var(--feige-text); letter-spacing: -1rpx;
}
.v2-wallet__amount-row { display: flex; gap: 48rpx; margin-top: 12rpx; }
.v2-wallet__amount { display: flex; flex-direction: column; gap: 4rpx; }
.v2-wallet__amount-value { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-secondary); }
.v2-wallet__amount-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wallet__balance-error, .v2-wallet__balance-empty { color: var(--feige-text-secondary); font-size: calc(26rpx * var(--feige-font-scale, 1)); }

/* 充值行：输入框柔底圆角，按钮 CTA 蓝大胶囊 */
.v2-wallet__topup { display: flex; align-items: center; gap: 16rpx; margin-top: 28rpx; }
.v2-wallet__topup-field { position: relative; flex: 1; display: flex; }
.v2-wallet__topup-input {
  flex: 1; height: 84rpx; padding: 0 28rpx;
  background: var(--feige-field-bg); border: 0; border-radius: var(--feige-radius-md);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); box-sizing: border-box;
  &::placeholder { color: var(--feige-text-tertiary); }
}
.v2-wallet__topup-btn {
  flex-shrink: 0; width: 180rpx; height: 84rpx; line-height: 84rpx; padding: 0;
  background: var(--feige-cta); color: var(--feige-on-cta); border: 0;
  border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
}
.v2-wallet__topup-hint { display: block; margin: 14rpx 8rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wallet__topup-hint--error { color: var(--feige-danger-text); }

/* 提现/记录次级操作：余额卡下方两个等宽入口 */
.v2-wallet__actions { display: flex; gap: 16rpx; margin-top: 24rpx; }
.v2-wallet__action {
  flex: 1; display: flex; align-items: center; justify-content: center; gap: 10rpx;
  height: 76rpx; background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg);
}
.v2-wallet__action-icon { width: 32rpx; height: 32rpx; }
.v2-wallet__action-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-wallet__action--disabled { opacity: 0.45; }
.v2-wallet__action-note { display: block; margin-top: 12rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }

/* 账单分类标签：横向滚动胶囊 */
.v2-wallet__filters { margin-top: 18rpx; white-space: nowrap; }
.v2-wallet__filter-row { display: inline-flex; gap: 12rpx; padding: 4rpx 0; }
.v2-wallet__filter {
  padding: 8rpx 24rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}
.v2-wallet__filter--active { background: var(--feige-cta); color: var(--feige-on-cta); font-weight: 600; }
.v2-wallet__range-row { display: flex; gap: 12rpx; margin-top: 12rpx; }
.v2-wallet__range {
  padding: 6rpx 20rpx; border-radius: var(--feige-radius-full);
  background: transparent; color: var(--feige-text-tertiary);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}
.v2-wallet__range--active { color: var(--feige-cta); font-weight: 600; }

/* 账单：通栏列表，发丝线分隔，无卡片容器无阴影 */
.v2-wallet__ledger { margin-top: 28rpx; }
.v2-wallet__ledger-title { display: block; font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); margin-bottom: 4rpx; }
.v2-wallet__ledger-row {
  display: flex; align-items: center; justify-content: space-between;
  padding: 26rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-wallet__ledger-main { display: flex; flex-direction: column; gap: 6rpx; }
.v2-wallet__ledger-cat { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 600; }
.v2-wallet__ledger-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-wallet__ledger-amount { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-wallet__ledger-amount--in { color: var(--feige-success-text); }
.v2-wallet__ledger-amount--out { color: var(--feige-text); }
.v2-wallet__empty-glyph { width: 72rpx; height: 72rpx; }
/* H5 下 Taro 不渲染原生 button，text-align 缺省是 start：只给 height+line-height 的胶囊
   会把「充值」顶到左边缘并被圆角切掉（390 实测 padding=0、ta=start） */
.v2-wallet__topup-btn { text-align: center; }
</style>
