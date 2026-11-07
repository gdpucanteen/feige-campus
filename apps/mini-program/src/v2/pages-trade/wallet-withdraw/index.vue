<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-withdraw feige-page">
    <!-- 顶栏 -->
    <view class="v2-withdraw__topbar">
      <view class="v2-withdraw__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-withdraw__back-icon" /></view>
      <text class="v2-withdraw__title">{{ t('mini.withdraw.title') }}</text>
      <view class="v2-withdraw__topbar-spacer" />
    </view>

    <!-- 可用余额 -->
    <view class="v2-withdraw__balance">
      <text class="v2-withdraw__balance-label">{{ t('mini.withdraw.availableLabel') }}</text>
      <text v-if="wallet" class="v2-withdraw__balance-value feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
      <view v-else-if="loadingBalance" class="feige-phase"><view class="feige-spinner" /></view>
      <text v-else class="v2-withdraw__balance-empty">{{ t('mini.withdraw.notOpened') }}</text>
    </view>

    <!-- 金额输入 -->
    <view class="v2-withdraw__amount">
      <text class="v2-withdraw__currency">¥</text>
      <input
        v-model="yuan"
        class="v2-withdraw__input feige-num"
        type="digit"
        :placeholder="t('mini.withdraw.inputPlaceholder')"
        placeholder-class="v2-withdraw__input-ph"
      />
    </view>
    <view class="v2-withdraw__quick">
      <view class="v2-withdraw__all feige-press" @tap="fillAll">{{ t('mini.withdraw.all') }}</view>
    </view>

    <!-- 说明 -->
    <view class="v2-withdraw__notes">
      <text class="v2-withdraw__note">{{ t('mini.withdraw.minNote', { min: minAmountYuanText }) }}</text>
      <text class="v2-withdraw__note">{{ t('mini.withdraw.reviewNote') }}</text>
      <text class="v2-withdraw__note">{{ t('mini.withdraw.arrivalNote') }}</text>
    </view>

    <!-- 错误/提示 -->
    <text v-if="hint" class="v2-withdraw__hint" :class="{ 'v2-withdraw__hint--error': hintError }">{{ hint }}</text>
    <!-- CTA -->
    <button class="v2-withdraw__cta feige-press" :disabled="!canSubmit || submitting" @tap="onSubmit">
      {{ submitting ? t('mini.withdraw.submitting') : t('mini.withdraw.cta') }}
    </button>

    <!-- 记录入口 -->
    <view class="v2-withdraw__records feige-press" @tap="goRecords">
      <text>{{ t('mini.withdraw.goRecords') }}</text>
      <view class="feige-i feige-i-chevron-gray v2-withdraw__records-arrow" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 提现申请表单（2026-10-28）。
 *
 * 如实提示优先：当前未接通真实出款轨道，服务端 POST /withdrawals 在冻结前 fail-closed
 * 返回 503 CAPABILITY_NOT_CONFIGURED——本页把该错误原样展示为"出款渠道未接通，请联系管理员"，
 * 绝不假装成功。余额不足（409）等业务错误同样如实透出。
 */
import { computed, onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { createWithdrawal, getWallet, getWithdrawalCapability, type WalletAccount } from '../../services/api/money'
import { getForumSettingsClient } from '../../services/api/content'
import { generateIdempotencyKey } from '../../services/api/client'
import { errorTextOf, formatMoney, parseYuanToMinor } from '../../pages/shared/page-utils'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const wallet = ref<WalletAccount | null>(null)
const loadingBalance = ref(true)
const capabilityState = ref<'loading' | 'enabled' | 'disabled'>('loading')
const yuan = ref('')
// 提现幂等键（SL-02，2026-11-02）：进入页面时生成一次，手动重试复用同一键——
// 此前每次提交都让 API 层新生成键，用户重试＝新键＝服务端可能落两笔提现单（双花形状）。
// 成功或金额变更时轮换；网络层对显式传入的键不再自造（client.ts L845 口径）。
const withdrawIdemKey = ref(generateIdempotencyKey())
watch(yuan, () => { withdrawIdemKey.value = generateIdempotencyKey() })
const submitting = ref(false)
const hint = ref('')
const hintError = ref(false)

// 单笔提现最低金额（forum_setting money.withdrawalMinAmountMinor，client 下发）：
// 拉取失败回退出厂 100（¥1）——服务端是权威裁决方，这里只是前置提示，不设防口径。
const minAmountMinor = ref(100)
/** 门槛的元展示（词条插值用）：去尾零；0=不限制时展示 0。 */
const minAmountYuanText = computed(() => {
  const s = (minAmountMinor.value / 100).toFixed(2)
  if (s.endsWith('.00')) return s.slice(0, -3)
  if (s.endsWith('0')) return s.slice(0, -1)
  return s
})

const amountMinor = computed(() => parseYuanToMinor(yuan.value))

const canSubmit = computed(() => {
  if (capabilityState.value !== 'enabled') return false
  if (!wallet.value || submitting.value) return false
  const minor = amountMinor.value
  if (minor === null) return false
  if (minor < minAmountMinor.value) return false
  return minor <= wallet.value.availableAmountMinor
})

async function loadCapability(): Promise<void> {
  try {
    const capability = await getWithdrawalCapability({ skipCache: true })
    capabilityState.value = capability.enabled ? 'enabled' : 'disabled'
    if (!capability.enabled) {
      hint.value = t('mini.withdraw.error.channelNotOpen')
      hintError.value = true
    }
  } catch {
    capabilityState.value = 'disabled'
    hint.value = t('mini.withdraw.error.channelNotOpen')
    hintError.value = true
  }
}

async function loadWallet(): Promise<void> {
  loadingBalance.value = true
  try {
    wallet.value = await getWallet()
  } catch {
    // 404 = 未开户；其余错误不阻断表单（用户看到可用余额空态即可）
    wallet.value = null
  } finally {
    loadingBalance.value = false
  }
}

function fillAll(): void {
  if (!wallet.value) return
  const minor = wallet.value.availableAmountMinor
  if (minor <= 0) return
  yuan.value = `${Math.floor(minor / 100)}.${(minor % 100).toString().padStart(2, '0')}`
  hint.value = ''; hintError.value = false
}

function validate(): string | null {
  const minor = amountMinor.value
  if (minor === null) return t('mini.withdraw.error.badAmount')
  if (minor < minAmountMinor.value) return t('mini.withdraw.error.tooSmall', { min: minAmountYuanText.value })
  if (wallet.value && minor > wallet.value.availableAmountMinor) return t('mini.withdraw.error.exceedsBalance')
  return null
}

async function onSubmit(): Promise<void> {
  if (submitting.value) return
  if (capabilityState.value !== 'enabled') {
    hint.value = t('mini.withdraw.error.channelNotOpen')
    hintError.value = true
    return
  }
  const invalid = validate()
  if (invalid) {
    hint.value = invalid; hintError.value = true
    return
  }
  const minor = amountMinor.value as number
  // 二次确认：金额 + 到账说明
  const confirmRes = await Taro.showModal({
    title: t('mini.withdraw.confirmTitle'),
    content: t('mini.withdraw.confirmContent', { amount: formatMoney(minor, wallet.value?.currency ?? 'CNY') }),
    confirmText: t('mini.withdraw.confirmOk'),
    cancelText: t('mini.withdraw.confirmCancel'),
  })
  if (!confirmRes.confirm) return

  submitting.value = true; hint.value = ''; hintError.value = false
  try {
    await createWithdrawal({ amountMinor: minor, currency: wallet.value?.currency ?? 'CNY' }, { skipRetry: true, idempotencyKey: withdrawIdemKey.value })
    await Taro.showModal({
      title: t('mini.withdraw.successTitle'),
      content: t('mini.withdraw.successMsg', { amount: formatMoney(minor, wallet.value?.currency ?? 'CNY') }),
      showCancel: false,
    })
    yuan.value = ''
    await loadWallet()
  } catch (cause) {
    const status = (cause as { httpStatus?: number })?.httpStatus
    const code = (cause as { code?: string })?.code
    // 503 / CAPABILITY_NOT_CONFIGURED：出款轨道未接通——如实告知联系管理员，绝不伪装成功
    if (status === 503 || code === 'CAPABILITY_NOT_CONFIGURED') {
      hint.value = t('mini.withdraw.error.channelNotOpen')
    } else {
      hint.value = errorTextOf(cause, t('mini.withdraw.error.submitFailed'))
    }
    hintError.value = true
  } finally {
    submitting.value = false
  }
}

function goBack(): void {
  Taro.navigateBack().catch(() => Taro.navigateTo({ url: '/v2/pages-trade/wallet/index' }))
}

function goRecords(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/withdrawals/index' }).catch(() => undefined)
}

/** 拉取 client 设置热读提现门槛：失败静默回退出厂 100（服务端是权威裁决方）。 */
async function loadMinAmount(): Promise<void> {
  try {
    const settings = await getForumSettingsClient({ skipCache: true })
    const raw = settings.values?.['money.withdrawalMinAmountMinor']
    const parsed = Number(raw)
    if (Number.isFinite(parsed) && parsed >= 0) {
      minAmountMinor.value = Math.floor(parsed)
    }
  } catch {
    // 保持 fallback 100：网络/设置不可用不得阻断提现表单。
  }
}

onMounted(() => { void loadWallet(); void loadCapability(); void loadMinAmount() })
</script>

<style lang="scss">
.v2-withdraw {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx);
  box-sizing: border-box;
}
.v2-withdraw__topbar {
  position: sticky; top: 0; z-index: 20;
  display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 0 12rpx;
  background: var(--feige-bg);
}
.v2-withdraw__back { display: flex; padding: 8rpx; }
.v2-withdraw__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-withdraw__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-withdraw__topbar-spacer { flex-shrink: 0; width: 56rpx; height: 1rpx; }

.v2-withdraw__balance {
  margin-top: 16rpx; padding: 32rpx 36rpx;
  background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg);
  display: flex; flex-direction: column; gap: 8rpx;
  /* 预留加载/已开户等高，避免 .feige-phase 撑高后数据到达时卡片塌缩 */
  min-height: 200rpx; justify-content: center; box-sizing: border-box;
}
.v2-withdraw__balance .feige-phase { padding: 0; }
.v2-withdraw__balance-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-withdraw__balance-value { font-size: calc(64rpx * var(--feige-font-scale, 1)); font-weight: 700; line-height: 1.1; color: var(--feige-text); }
.v2-withdraw__balance-empty { color: var(--feige-text-secondary); font-size: calc(26rpx * var(--feige-font-scale, 1)); }

.v2-withdraw__amount {
  display: flex; align-items: center; gap: 16rpx; margin-top: 36rpx; padding: 0 8rpx;
  border-bottom: 1rpx solid var(--feige-hairline);
}
.v2-withdraw__currency { font-size: calc(48rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-withdraw__input { flex: 1; height: 88rpx; font-size: calc(48rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-withdraw__input-ph { color: var(--feige-text-tertiary); font-weight: 400; }
.v2-withdraw__quick { display: flex; justify-content: flex-end; margin-top: 16rpx; }
.v2-withdraw__all {
  font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-cta);
  padding: 8rpx 20rpx; border: 1rpx solid var(--feige-cta); border-radius: var(--feige-radius-full);
}

.v2-withdraw__notes { margin-top: 36rpx; display: flex; flex-direction: column; gap: 10rpx; padding: 0 8rpx; }
.v2-withdraw__note { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }

.v2-withdraw__hint { display: block; margin: 24rpx 8rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-withdraw__hint--error { color: var(--feige-danger); }

.v2-withdraw__cta {
  margin-top: 40rpx; height: 88rpx; line-height: 88rpx;
  background: var(--feige-cta); color: #ffffff; border: 0; border-radius: var(--feige-radius-full);
  font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
}

.v2-withdraw__records {
  margin-top: 32rpx; display: flex; align-items: center; justify-content: center; gap: 8rpx;
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
}
.v2-withdraw__records-arrow { width: 28rpx; height: 28rpx; transform: rotate(90deg); }
</style>
