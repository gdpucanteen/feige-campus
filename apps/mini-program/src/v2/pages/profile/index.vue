<template>
  <view class="v2-profile">
    <view v-if="state === 'loading'" class="v2-profile__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-profile__phase v2-profile__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-profile__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-profile__body">
      <!-- 身份卡：me() 成功即渲染；认证状态来自 /verifications/me（无记录=未提交，如实显示） -->
      <view class="v2-profile__card v2-profile__identity">
        <view class="v2-profile__avatar">
          <text>{{ avatarInitial }}</text>
        </view>
        <view class="v2-profile__identity-main">
          <text class="v2-profile__nickname">{{ user?.nickname || '同学' }}</text>
          <view class="v2-profile__tags">
            <text class="v2-profile__tag">{{ user?.tenantName || `租户 ${user?.tenantId ?? '-'}` }}</text>
            <text class="v2-profile__tag" :class="`v2-profile__tag--${verificationTone}`">{{ verificationLabel }}</text>
          </view>
        </view>
        <button
          v-if="verificationLabel !== '已认证'"
          class="v2-profile__verify-btn"
          @tap="goAuth"
        >去认证</button>
        <button class="v2-profile__settings-btn" @tap="goSettings">隐私设置</button>
        <button class="v2-profile__settings-btn" @tap="goSecurity">账号安全</button>
      </view>

      <!-- 钱包卡：未开户（404）是合法状态，如实展示而不是当错误；
           "公开钱包入口"隐私开关关闭时不渲染该卡（读取失败按开处理：这是本人视角，读不到设置不应隐藏自己的钱包） -->
      <view v-if="walletEntryVisible" class="v2-profile__card">
        <view class="v2-profile__card-head">
          <text class="v2-profile__card-title">钱包</text>
          <text v-if="walletError" class="v2-profile__card-error">{{ walletError }}</text>
        </view>
        <view v-if="wallet" class="v2-profile__wallet">
          <view class="v2-profile__amount">
            <text class="v2-profile__amount-value">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
            <text class="v2-profile__amount-label">可用</text>
          </view>
          <view class="v2-profile__amount">
            <text class="v2-profile__amount-value">{{ formatMoney(wallet.frozenAmountMinor, wallet.currency) }}</text>
            <text class="v2-profile__amount-label">冻结</text>
          </view>
          <view class="v2-profile__amount">
            <text class="v2-profile__amount-value">{{ wallet.escrowHeldAmountMinor ? formatMoney(wallet.escrowHeldAmountMinor, wallet.currency) : '—' }}</text>
            <text class="v2-profile__amount-label">担保中</text>
          </view>
          <view v-if="wallet.pointsBalance !== undefined" class="v2-profile__amount">
            <text class="v2-profile__amount-value">{{ wallet.pointsBalance }}</text>
            <text class="v2-profile__amount-label">积分</text>
          </view>
        </view>
        <view v-else-if="!walletError" class="v2-profile__muted">尚未开通钱包，首笔充值/交易时自动开户</view>
      </view>

      <!-- 最近订单卡：只读列表，空/错各自如实 -->
      <view class="v2-profile__card">
        <view class="v2-profile__card-head">
          <text class="v2-profile__card-title">最近订单</text>
          <text v-if="paymentsError" class="v2-profile__card-error">{{ paymentsError }}</text>
        </view>
        <view v-if="payments.length > 0" class="v2-profile__orders">
          <view
            v-for="order in payments"
            :key="order.id"
            class="v2-profile__order"
          >
            <text class="v2-profile__order-biz">{{ bizLabel(order.bizType) }}</text>
            <text class="v2-profile__order-amount">{{ formatMoney(order.amountMinor, order.currency) }}</text>
            <text class="v2-profile__order-state">{{ order.status }}</text>
          </view>
        </view>
        <view v-else-if="!paymentsError" class="v2-profile__muted">暂无订单</view>
      </view>

      <!-- 功能入口：每个入口指向的消费端页面由对应功能提供；入口存在而页面缺失视为缺陷 -->
      <view class="v2-profile__card v2-profile__menu">
        <view class="v2-profile__menu-row" @tap="go('/v2/pages/notifications/index')"><text class="v2-profile__menu-label">通知中心</text><text class="v2-profile__menu-arrow">›</text></view>
        <view class="v2-profile__menu-row" @tap="go('/v2/pages/campus/index')"><text class="v2-profile__menu-label">校园公告 · 活动</text><text class="v2-profile__menu-arrow">›</text></view>
        <view class="v2-profile__menu-row" @tap="go('/v2/pages/favorites/index')"><text class="v2-profile__menu-label">我的收藏</text><text class="v2-profile__menu-arrow">›</text></view>
        <view class="v2-profile__menu-row" @tap="go('/v2/pages-trade/listing-publish/index')"><text class="v2-profile__menu-label">发布二手</text><text class="v2-profile__menu-arrow">›</text></view>
        <view class="v2-profile__menu-row" @tap="go('/v2/pages-trade/rider-onboarding/index')"><text class="v2-profile__menu-label">骑手入驻</text><text class="v2-profile__menu-arrow">›</text></view>
        <view class="v2-profile__menu-row" @tap="go('/v2/pages/feedback/index')"><text class="v2-profile__menu-label">提交反馈</text><text class="v2-profile__menu-arrow">›</text></view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：个人中心（身份 + 钱包 + 最近订单）。
 * 聚合页的降级口径：me() 是页面主态（失败整页 error）；钱包/认证/订单是分区事实，
 * 各自失败只在自己的卡片显示稳定错误文案，不拖垮整页——一份数据失败不该隐藏其它事实。
 * 钱包 404（未开户）与认证 404（未提交）都是合法业务状态，不渲染为错误。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { getWallet, listPayments, type PaymentOrder, type WalletAccount } from '../../services/api/money'
import { me, myVerification, getProfilePrivacy } from '../../services/api/identity'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { errorTextOf, formatMoney, type PagePhase } from '../shared/page-utils'

const BIZ_LABELS: Record<string, string> = {
  WALLET_TOP_UP: '充值',
  VIP: '会员',
  AI_TOKEN: 'AI 点数',
  SCORE_REDEEM: '积分兑换',
  TIP: '打赏',
  ERRAND: '跑腿',
  SECONDHAND: '二手',
  ACTIVITY: '活动',
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const user = ref<CurrentUser | null>(null)
const verification = ref<StudentVerification | null>(null)
const verificationAbsent = ref(false)
const wallet = ref<WalletAccount | null>(null)
const walletError = ref('')
const walletEntryVisible = ref(true)
const payments = ref<PaymentOrder[]>([])
const paymentsError = ref('')

const avatarInitial = computed(() => (user.value?.nickname || '?').slice(0, 1))

const VERIFICATION_LABELS: Record<string, string> = {
  UNVERIFIED: '未认证',
  PENDING: '审核中',
  VERIFIED: '已认证',
  REJECTED: '未通过',
  EXPIRED: '认证已过期',
  REVOKED: '认证已撤销',
}

const verificationLabel = computed(() => {
  // 认证状态一律渲染中文文案，绝不把英文枚举原样透给用户
  if (verificationAbsent.value) return '未认证'
  return VERIFICATION_LABELS[verification.value?.status ?? user.value?.verification ?? '']
    ?? VERIFICATION_LABELS[user.value?.verification ?? '']
    ?? '未认证'
})

const verificationTone = computed(() => (verificationLabel.value === '已认证' ? 'ok' : 'warn'))

function bizLabel(bizType: string): string {
  return BIZ_LABELS[bizType] ?? bizType
}

function goAuth(): void {
  Taro.navigateTo({ url: '/v2/pages/auth/index' })
}

function goSettings(): void {
  Taro.navigateTo({ url: '/v2/pages/settings/index' })
}

function goSecurity(): void {
  Taro.navigateTo({ url: '/v2/pages/security/index' })
}

function go(url: string): void {
  if (url) Taro.navigateTo({ url })
}

async function loadSections(): Promise<void> {
  walletError.value = ''
  paymentsError.value = ''
  const results = await Promise.allSettled([
    getWallet(),
    listPayments({ limit: 5 }),
    getProfilePrivacy(),
  ])
  const walletResult = results[0]
  const paymentsResult = results[1]
  const privacyResult = results[2]
  if (privacyResult.status === 'fulfilled') {
    // 隐私开关消费点：showWalletEntry=false 时不渲染钱包卡（此前只写不读，开关无效果）
    walletEntryVisible.value = privacyResult.value.showWalletEntry !== false
  } else {
    walletEntryVisible.value = true
  }
  if (walletResult.status === 'fulfilled') {
    wallet.value = walletResult.value
  } else {
    wallet.value = null
    // 未开户（RESOURCE_NOT_FOUND 404）不是错误：文案引导而非告警
    walletError.value = walletResult.reason instanceof V2ApiError && walletResult.reason.httpStatus === 404
      ? ''
      : errorTextOf(walletResult.reason, '钱包信息加载失败')
  }
  if (paymentsResult.status === 'fulfilled') {
    payments.value = paymentsResult.value.items
  } else {
    payments.value = []
    paymentsError.value = errorTextOf(paymentsResult.reason, '订单加载失败')
  }
}

async function loadVerification(): Promise<void> {
  verificationAbsent.value = false
  verification.value = null
  try {
    verification.value = await myVerification()
  } catch (cause) {
    // 从未提交过认证：404 是业务事实，引导条已由 verificationLabel 呈现
    verificationAbsent.value = cause instanceof V2ApiError && cause.httpStatus === 404
  }
}

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  try {
    user.value = await me()
    await Promise.allSettled([loadVerification(), loadSections()])
    state.value = 'success'
  } catch (cause) {
    if (!silent) {
      errorText.value = errorTextOf(cause, '个人信息加载失败')
      state.value = 'error'
    }
  }
}

defineExpose({
  state,
  errorText,
  user,
  verification,
  verificationLabel,
  wallet,
  walletError,
  walletEntryVisible,
  payments,
  paymentsError,
  bizLabel,
  load,
  goSettings,
  goSecurity,
  go,
})

onMounted(() => {
  void load()
})

// tab 页切回静默刷新：认证完成/钱包变动后回到"我的"立即看到新事实，不闪整页 loading
useDidShow(() => {
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})
</script>

<style lang="scss">
.v2-profile {
  min-height: 100vh;
  background: #f5f6fa;

  &__phase { padding: 160rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__body { padding: 24rpx; display: flex; flex-direction: column; gap: 20rpx; }
  &__card {
    background: #fff;
    border-radius: 16rpx;
    padding: 24rpx;
    display: flex;
    flex-direction: column;
    gap: 16rpx;
  }
  &__identity { flex-direction: row; align-items: center; gap: 20rpx; }
  &__avatar {
    width: 96rpx;
    height: 96rpx;
    border-radius: 50%;
    background: #eef0ff;
    color: #4f46e5;
    font-size: 36rpx;
    font-weight: 600;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  &__identity-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__nickname { font-size: 32rpx; font-weight: 600; color: #1d2129; }
  &__tags { display: flex; gap: 12rpx; flex-wrap: wrap; }
  &__tag {
    font-size: 20rpx;
    color: #4e5969;
    background: #f2f3f5;
    border-radius: 8rpx;
    padding: 4rpx 12rpx;
    &--ok { color: #00b42a; background: #e8ffea; }
    &--warn { color: #d46b08; background: #fff7e8; }
  }
  &__verify-btn {
    width: 140rpx;
    height: 64rpx;
    line-height: 64rpx;
    background: #4f46e5;
    color: #fff;
    border-radius: 32rpx;
    font-size: 24rpx;
    flex-shrink: 0;
  }
  &__settings-btn {
    width: 140rpx;
    height: 64rpx;
    line-height: 64rpx;
    background: transparent;
    color: #4f46e5;
    border: 2rpx solid #4f46e5;
    border-radius: 32rpx;
    font-size: 24rpx;
    flex-shrink: 0;
    margin-left: 8rpx;
  }
  &__card-head { display: flex; align-items: center; gap: 16rpx; }
  &__card-title { font-size: 28rpx; font-weight: 600; color: #1d2129; }
  &__card-error { font-size: 22rpx; color: #d03050; }
  &__wallet { display: flex; gap: 24rpx; flex-wrap: wrap; }
  &__amount { display: flex; flex-direction: column; gap: 4rpx; min-width: 140rpx; }
  &__amount-value { font-size: 30rpx; font-weight: 600; color: #1d2129; }
  &__amount-label { font-size: 22rpx; color: #86909c; }
  &__orders { display: flex; flex-direction: column; gap: 12rpx; }
  &__order {
    display: flex;
    align-items: center;
    gap: 16rpx;
    font-size: 26rpx;
    color: #4e5969;
    border-bottom: 2rpx solid #f2f3f5;
    padding-bottom: 12rpx;
  }
  &__order-biz { width: 140rpx; color: #1d2129; }
  &__order-amount { font-weight: 600; }
  &__order-state { margin-left: auto; color: #86909c; font-size: 24rpx; }
  &__muted { font-size: 24rpx; color: #c9cdd4; }
  &__menu { padding: 8rpx 24rpx; gap: 0; }
  &__menu-row {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 24rpx 0;
    border-bottom: 2rpx solid #f2f3f5;
    &:last-child { border-bottom: none; }
    &:active { opacity: 0.7; }
  }
  &__menu-label { flex: 1; font-size: 28rpx; color: #1d2129; }
  &__menu-arrow { color: #c9cdd4; font-size: 32rpx; }
  &__retry { margin: 16rpx 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
