<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-profile feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-profile__body">
      <!-- 身份卡：me() 成功即渲染；认证状态来自 /verifications/me（无记录=未提交，如实显示） -->
      <view class="v2-profile__identity">
        <view class="v2-profile__identity-glow" />
        <view class="feige-avatar feige-avatar--lg v2-profile__avatar">
          <text>{{ avatarInitial }}</text>
        </view>
        <view class="v2-profile__identity-main">
          <text class="v2-profile__nickname">{{ user?.nickname || '同学' }}</text>
          <view class="v2-profile__tags">
            <text class="feige-tag">{{ user?.tenantName || `租户 ${user?.tenantId ?? '-'}` }}</text>
            <text class="feige-tag" :class="verificationTone === 'ok' ? 'feige-tag--green' : 'feige-tag--orange'">{{ verificationLabel }}</text>
          </view>
        </view>
        <view class="v2-profile__identity-actions">
          <button
            v-if="verificationLabel !== '已认证'"
            class="feige-pill v2-profile__identity-btn"
            @tap="goAuth"
          >去认证</button>
          <button class="feige-pill feige-pill--plain v2-profile__identity-btn" @tap="goSettings">隐私设置</button>
          <button class="feige-pill feige-pill--plain v2-profile__identity-btn" @tap="goSecurity">账号安全</button>
        </view>
      </view>

      <!-- 钱包卡：未开户（404）是合法状态，如实展示而不是当错误；
           "公开钱包入口"隐私开关关闭时不渲染该卡（读取失败按开处理：这是本人视角，读不到设置不应隐藏自己的钱包） -->
      <view v-if="walletEntryVisible" class="feige-card v2-profile__card">
        <view class="v2-profile__card-head">
          <view class="v2-profile__card-chip"><view class="feige-i feige-i-wallet-indigo v2-profile__card-glyph" /></view>
          <text class="v2-profile__card-title">钱包</text>
          <text class="v2-profile__card-link feige-press" @tap.stop="openWallet">充值 / 账单 ›</text>
          <text v-if="walletError" class="v2-profile__card-error">{{ walletError }}</text>
        </view>
        <view v-if="wallet" class="v2-profile__wallet">
          <view class="v2-profile__amount">
            <text class="v2-profile__amount-value feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
            <text class="v2-profile__amount-label">可用</text>
          </view>
          <view class="v2-profile__amount">
            <text class="v2-profile__amount-value feige-num">{{ formatMoney(wallet.frozenAmountMinor, wallet.currency) }}</text>
            <text class="v2-profile__amount-label">冻结</text>
          </view>
          <view class="v2-profile__amount">
            <text class="v2-profile__amount-value feige-num">{{ wallet.escrowHeldAmountMinor ? formatMoney(wallet.escrowHeldAmountMinor, wallet.currency) : '—' }}</text>
            <text class="v2-profile__amount-label">担保中</text>
          </view>
          <view v-if="wallet.pointsBalance !== undefined" class="v2-profile__amount">
            <text class="v2-profile__amount-value feige-num">{{ wallet.pointsBalance }}</text>
            <text class="v2-profile__amount-label">积分</text>
          </view>
        </view>
        <view v-else-if="!walletError" class="v2-profile__muted">尚未开通钱包，首笔充值/交易时自动开户</view>
      </view>

      <!-- 最近订单卡：只读列表，空/错各自如实 -->
      <view class="feige-card v2-profile__card">
        <view class="v2-profile__card-head">
          <view class="v2-profile__card-chip"><view class="feige-i feige-i-receipt-indigo v2-profile__card-glyph" /></view>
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
            <text class="v2-profile__order-amount feige-num">{{ formatMoney(order.amountMinor, order.currency) }}</text>
            <text class="v2-profile__order-state">{{ order.status }}</text>
          </view>
        </view>
        <view v-else-if="!paymentsError" class="v2-profile__muted">暂无订单</view>
      </view>

      <!-- 功能入口：每个入口指向的消费端页面由对应功能提供；入口存在而页面缺失视为缺陷 -->
      <view class="feige-cells">
        <view class="feige-cell" @tap="go('/v2/pages/notifications/index')">
          <view class="v2-profile__menu-icon"><view class="feige-i feige-i-bell-indigo v2-profile__menu-glyph" /></view>
          <text class="feige-cell__label">通知中心</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/campus/index')">
          <view class="v2-profile__menu-icon"><view class="feige-i feige-i-building-indigo v2-profile__menu-glyph" /></view>
          <text class="feige-cell__label">校园公告 · 活动</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/favorites/index')">
          <view class="v2-profile__menu-icon"><view class="feige-i feige-i-star-gold v2-profile__menu-glyph" /></view>
          <text class="feige-cell__label">我的收藏</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/listing-publish/index')">
          <view class="v2-profile__menu-icon"><view class="feige-i feige-i-tag-indigo v2-profile__menu-glyph" /></view>
          <text class="feige-cell__label">发布二手</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/rider-onboarding/index')">
          <view class="v2-profile__menu-icon"><view class="feige-i feige-i-box-indigo v2-profile__menu-glyph" /></view>
          <text class="feige-cell__label">骑手入驻</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/feedback/index')">
          <view class="v2-profile__menu-icon"><view class="feige-i feige-i-comment-indigo v2-profile__menu-glyph" /></view>
          <text class="feige-cell__label">提交反馈</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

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
import { errorTextOf, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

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
const errorKind = ref<PageErrorKind>('error')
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

/** 钱包卡 → 钱包页（余额/充值/账单，pages-trade 子包）。 */
function openWallet(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/wallet/index' })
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
      const info = describePageError(cause, '个人信息加载失败')
      errorText.value = info.text
      errorKind.value = info.kind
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
  background: var(--feige-bg);

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body {
    padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
    display: flex;
    flex-direction: column;
    gap: 22rpx;
  }
  &__identity {
    position: relative;
    overflow: hidden;
    display: flex;
    align-items: center;
    gap: 22rpx;
    padding: 34rpx 30rpx;
    background: var(--feige-primary-grad);
    border-radius: var(--feige-radius-xl);
    box-shadow: 0 16rpx 36rpx rgba(79, 70, 229, 0.30);
  }
  &__identity-glow {
    position: absolute;
    right: -60rpx;
    top: -80rpx;
    width: 280rpx;
    height: 280rpx;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.14);
    pointer-events: none;
  }
  &__avatar {
    box-shadow: 0 6rpx 16rpx rgba(0, 0, 0, 0.18);
    background: rgba(255, 255, 255, 0.22);
  }
  &__identity-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 12rpx; }
  &__nickname { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: #ffffff; }
  &__tags { display: flex; gap: 10rpx; flex-wrap: wrap; }
  &__tags .feige-tag {
    background: rgba(255, 255, 255, 0.18);
    color: #ffffff;
  }
  &__tags .feige-tag--green { background: rgba(255, 255, 255, 0.18); color: #d1fae5; }
  &__tags .feige-tag--orange { background: rgba(255, 255, 255, 0.18); color: #fef3c7; }
  &__identity-actions { display: flex; flex-direction: column; gap: 10rpx; }
  &__identity-btn {
    background: rgba(255, 255, 255, 0.2);
    color: #ffffff;
    box-shadow: none;
    height: 54rpx;
    line-height: 54rpx;
  }
  &__card {
    padding: 28rpx;
    display: flex;
    flex-direction: column;
    gap: 20rpx;
  }
  &__card-head { display: flex; align-items: center; gap: 14rpx; }
  &__card-chip {
    width: 48rpx; height: 48rpx; border-radius: 14rpx;
    background: var(--feige-primary-soft);
    display: flex; align-items: center; justify-content: center;
  }
  &__card-glyph { width: 26rpx; height: 26rpx; }
  &__card-title { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__card-link { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__card-error { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__wallet { display: flex; gap: 24rpx; flex-wrap: wrap; }
  &__amount { display: flex; flex-direction: column; gap: 4rpx; min-width: 140rpx; }
  &__amount-value { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__amount-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__orders { display: flex; flex-direction: column; }
  &__order {
    display: flex;
    align-items: center;
    gap: 16rpx;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    border-bottom: 1rpx solid var(--feige-border);
    padding: 18rpx 0;
    &:last-child { border-bottom: 0; padding-bottom: 0; }
  }
  &__order-biz { width: 150rpx; color: var(--feige-text); font-weight: 600; }
  &__order-amount { font-weight: 700; color: var(--feige-text); }
  &__order-state { margin-left: auto; color: var(--feige-text-tertiary); font-size: calc(23rpx * var(--feige-font-scale, 1)); }
  &__muted { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__menu-icon {
    width: 52rpx; height: 52rpx; border-radius: 16rpx;
    background: var(--feige-primary-soft);
    display: flex; align-items: center; justify-content: center;
  }
  &__menu-glyph { width: 27rpx; height: 27rpx; }
  .feige-cell { padding: 26rpx 26rpx; }
  .feige-cell__arrow { width: 26rpx; height: 26rpx; }
}
</style>
