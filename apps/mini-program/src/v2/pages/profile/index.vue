<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-profile feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-profile__body">
      <!-- 管理模式黄条（仅管理员可见且手动开启后出现）：提醒当前处于管理视图，长按帖子/评论出管理菜单 -->
      <view v-if="adminModeEnabled" class="v2-profile__admin-banner">
        <view class="feige-i feige-i-shield-indigo v2-profile__admin-banner-icon" />
        <text>管理模式已开启</text>
      </view>

      <!-- 账号受限状态卡（被禁言/被拉黑本人视角）：TODO(backend) 等 /auth/me 下发受限字段后由 store 驱动 -->
      <view v-if="restriction.kind === 'MUTED'" class="v2-profile__restrict-card">
        <text class="v2-profile__restrict-title">禁言中</text>
        <text class="v2-profile__restrict-detail">{{ muteStatusText }}</text>
      </view>
      <view v-else-if="restriction.kind === 'BANNED'" class="v2-profile__restrict-card v2-profile__restrict-card--banned">
        <text class="v2-profile__restrict-title">账号已被限制使用</text>
        <text class="v2-profile__restrict-detail">如有疑问请联系平台客服</text>
      </view>

      <!-- ══════════════════════════════════════════════════════════════════
           页面三层结构（壳低代码 + 芯硬编码）：
             ① 顶部壳 —— 可配区：用户信息卡（头像/昵称/认证标签）+ 统计行，当前硬编码默认布局，
                          提取为独立区块，后续由低代码 PageHeader/UserCard 配置渲染替换
             ② 业务芯 —— 硬编码：交易宫格 + 最近订单 + 功能菜单列表，不动
             ③ 底部壳 —— 可配区：钱包入口 + 会员推广位（OperationSlot 预留区），
                          后续运营卡由低代码 OperationSlot 渲染
           暗色模式一律走 --feige-* CSS 变量。
           ══════════════════════════════════════════════════════════════════ -->
      <!-- ── ① 顶部壳（可配区）开始：身份区 + 统计行 ── -->
      <!-- 身份区：me() 成功即渲染；认证状态来自 /verifications/me（无记录=未提交，如实显示）。
           Threads 式扁平排版（2026-10-07 实测口径）：页面底色直出、无渐变卡/光晕/投影，
           品牌渐变只保留在头像本身（与全站头像同源） -->
      <view class="v2-profile__identity">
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
        </view>
      </view>

      <!-- 统计行（对标闲鱼：收藏/关注/粉丝），点击进各自列表；加载失败显示 — 不编造 0 -->
      <view class="v2-profile__stats">
        <view class="v2-profile__stat" @tap="go('/v2/pages-trade/favorites/index')">
          <text class="v2-profile__stat-num feige-num">{{ favoriteCount ?? '—' }}</text>
          <text class="v2-profile__stat-label">我的收藏</text>
        </view>
        <view class="v2-profile__stat" @tap="goFollows('FOLLOWING')">
          <text class="v2-profile__stat-num feige-num">{{ followingCount ?? '—' }}</text>
          <text class="v2-profile__stat-label">我的关注</text>
        </view>
        <view class="v2-profile__stat" @tap="goFollows('FOLLOWERS')">
          <text class="v2-profile__stat-num feige-num">{{ followersCount ?? '—' }}</text>
          <text class="v2-profile__stat-label">粉丝</text>
        </view>
      </view>
      <!-- /① 顶部壳（身份卡 + 统计行 结束） -->

      <!-- ── ② 业务芯（硬编码，不动）：交易宫格 + 最近订单 + 功能菜单列表 ── -->
      <!-- 我的交易宫格（对标闲鱼"我的交易"）：发布 / 卖出 / 买入 / 在售 -->
      <view class="feige-card v2-profile__card">
        <view class="v2-profile__card-head">
          <text class="v2-profile__card-title">我的交易</text>
        </view>
        <view class="v2-profile__trade-grid">
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/listing-publish/index')">
            <view class="feige-i feige-i-tag-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">我发布的</text>
          </view>
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/secondhand-order/index?tab=SELLER')">
            <view class="feige-i feige-i-receipt-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">我卖出的</text>
          </view>
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/secondhand-order/index?tab=BUYER')">
            <view class="feige-i feige-i-box-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">我买到的</text>
          </view>
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/secondhand-order/index?tab=MINE')">
            <view class="feige-i feige-i-star-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">我的在售</text>
          </view>
        </view>
      </view>

      <!-- 最近订单卡：只读列表，空/错各自如实 -->
      <view class="feige-card v2-profile__card">
        <view class="v2-profile__card-head">
          <view class="feige-i feige-i-receipt-gray v2-profile__card-glyph" />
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

      <!-- 功能入口：单色线性图标（与全站图标语言一致，Threads 式极简）；每个入口指向的消费端页面由对应功能提供；入口存在而页面缺失视为缺陷 -->
      <view class="feige-cells">
        <view class="feige-cell" @tap="go('/v2/pages-trade/notifications/index')">
          <view class="feige-i feige-i-bell-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">通知中心</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/campus/index')">
          <view class="feige-i feige-i-building-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">校园公告 · 活动</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/favorites/index')">
          <view class="feige-i feige-i-star-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">我的收藏</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/membership/index')">
          <view class="feige-i feige-i-crown-gold v2-profile__menu-glyph" />
          <text class="feige-cell__label">会员中心</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/listing-publish/index')">
          <view class="feige-i feige-i-tag-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">发布二手</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/rider-onboarding/index')">
          <view class="feige-i feige-i-box-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">骑手入驻</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 校园跑腿产品入口（F1 顶部减法）：信息流四宫格撤下后，跑腿的正式入口在"我的"；
             跑腿是独立产品线（下单/接单/骑手），不该占据信息流顶部的常驻卡位 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/errand-order/index')">
          <view class="feige-i feige-i-send-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">校园跑腿</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 地址簿（V70）：跑腿取送/二手自取共用的常用地址管理 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/address-book/index')">
          <view class="feige-i feige-i-home-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">地址簿</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/feedback/index')">
          <view class="feige-i feige-i-comment-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">提交反馈</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 切换学校（F1 顶部减法）：切校是身份/账号动作，入口随四宫格撤下移入"我的"；
             目标页由服务端重签租户令牌，旧校本地缓存整体清除（见 school-switch 页） -->
        <view class="feige-cell" @tap="go('/v2/pages/school-switch/index')">
          <view class="feige-i feige-i-building-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">切换学校</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="goSettings">
          <view class="feige-i feige-i-gear-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">设置</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="goSecurity">
          <view class="feige-i feige-i-shield-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">账号安全</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 管理模式开关：仅内容管理员（MODERATOR/SCHOOL_ADMIN/PLATFORM_ADMIN）可见；
             角色以服务端 me() 下发为准，普通用户整行不渲染 -->
        <view v-if="isAdminUser" class="feige-cell v2-profile__admin-cell" @tap="toggleAdminMode">
          <view class="feige-i feige-i-shield-indigo v2-profile__menu-glyph" />
          <text class="feige-cell__label">管理模式</text>
          <!-- 手写开关（全站无 Taro <switch> 用例；手写 pill 与 Threads 拍平风一致） -->
          <view class="v2-profile__admin-toggle" :class="{ 'v2-profile__admin-toggle--on': adminModeEnabled }">
            <view class="v2-profile__admin-toggle-knob" />
          </view>
        </view>
      </view>
      <!-- /② 业务芯（交易宫格 + 最近订单 + 功能菜单列表 结束） -->

      <!-- ── ③ 底部壳（可配区）：钱包入口 + 会员推广位 = OperationSlot 预留区。
           钱包卡保持现有样式与逻辑不动（未开户 404 如实展示；隐私开关关闭时不渲染）；
           结构上整体划为可配置区，后续会员推广卡/运营位由低代码 OperationSlot 配置渲染替换。 -->
      <view class="v2-profile__shell-bottom">
        <!-- 钱包卡：未开户（404）是合法状态，如实展示而不是当错误；
             "公开钱包入口"隐私开关关闭时不渲染该卡（读取失败按开处理：这是本人视角，读不到设置不应隐藏自己的钱包） -->
        <view v-if="walletEntryVisible" class="feige-card v2-profile__card">
          <view class="v2-profile__card-head">
            <view class="feige-i feige-i-wallet-gray v2-profile__card-glyph" />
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
          </view>
          <view v-else-if="!walletError" class="v2-profile__muted">尚未开通钱包，首笔充值/交易时自动开户</view>
        </view>

        <!-- 会员推广位占位（OperationSlot 预留）：当前空占位零高度；
             低代码运营配置发布后由 LowcodeOperationSlot 渲染会员/推广卡片，色值走 --feige-* 变量 -->
        <view class="v2-profile__shell-slot" />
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
import { listFavoriteFolders, listFollows } from '../../services/api/content'
import { getWallet, listPayments, type PaymentOrder, type WalletAccount } from '../../services/api/money'
import { me, myVerification, getProfilePrivacy } from '../../services/api/identity'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { errorTextOf, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import { adminModeEnabled, isAdminRole, resetAdminMode, setAdminModeEnabled } from '../shared/admin-mode'
import { accountRestriction, alertAccountRestrictionOnEnter, formatMuteRemaining } from '../shared/account-restriction'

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

// ---------- 管理模式（仅内容管理员可见开关；角色以服务端 me() 下发为准） ----------
const isAdminUser = computed(() => isAdminRole(user.value?.role))

/** 点按整行切换管理模式：与本地存储同步（setAdminModeEnabled 内部写存储）。 */
function toggleAdminMode(): void {
  setAdminModeEnabled(!adminModeEnabled.value)
}

// ---------- 账号受限状态（被禁言/被拉黑本人视角，TODO(backend) 等 /auth/me 下发字段后由 store 驱动） ----------
const restriction = accountRestriction
const muteStatusText = computed(() => {
  if (restriction.value.kind !== 'MUTED') return ''
  const remaining = formatMuteRemaining(restriction.value.muteExpiresAt)
  return remaining ? `剩余时间：${remaining}` : '永久禁言中'
})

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
  Taro.navigateTo({ url: '/v2/pages-trade/security/index' })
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
    // 角色不再是管理员（换号/角色被回收）时强制复位管理模式：本地开关只是阅读偏好，不构成权限
    if (!isAdminRole(user.value.role)) resetAdminMode()
    // 被拉黑用户进任意页面都弹窗（每会话一次，模块内去重）
    alertAccountRestrictionOnEnter()
    await Promise.allSettled([loadVerification(), loadSections(), loadTradeStats()])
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

// ---------- 二手对标：统计行（收藏/关注/粉丝），失败显示 — 不编造 0 ----------
const favoriteCount = ref<number | null>(null)
const followingCount = ref<number | null>(null)
const followersCount = ref<number | null>(null)

async function loadTradeStats(): Promise<void> {
  const userId = user.value?.userId
  if (!userId) return
  // 关注/粉丝只取计数：走契约 FollowListResponse.total（论坛 P3-8 补的必填真实总数），
  // limit 取 1 即可——此前按一页 items 长度近似，超过一页就被压成 99。
  const [fav, following, followers] = await Promise.allSettled([
    listFavoriteFolders({ limit: 50 }),
    listFollows({ userId, relation: 'FOLLOWING', limit: 1 }),
    listFollows({ userId, relation: 'FOLLOWERS', limit: 1 }),
  ])
  if (fav.status === 'fulfilled') {
    favoriteCount.value = fav.value.items.reduce((sum, folder) => sum + (folder.itemCount ?? 0), 0)
  }
  if (following.status === 'fulfilled') followingCount.value = following.value.total ?? 0
  if (followers.status === 'fulfilled') followersCount.value = followers.value.total ?? 0
}

function goFollows(relation: 'FOLLOWING' | 'FOLLOWERS'): void {
  const userId = user.value?.userId
  if (!userId) return
  void Taro.navigateTo({ url: `/v2/pages-trade/follows/index?userId=${userId}&relation=${relation}` })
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
  favoriteCount,
  followingCount,
  followersCount,
  loadTradeStats,
  goFollows,
  load,
  goSettings,
  goSecurity,
  go,
  isAdminUser,
  toggleAdminMode,
  muteStatusText,
  adminModeEnabled,
})

onMounted(() => {
  void load()
})

// tab 页切回静默刷新：认证完成/钱包变动后回到"我的"立即看到新事实，不闪整页 loading
useDidShow(() => {
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})
// 自定义 tabBar 激活态同步（weapp）
useDidShow(() => {
  const page = Taro.getCurrentInstance()?.page as unknown as { getTabBar?: () => { setData?: (d: Record<string, unknown>) => void } } | undefined
  page?.getTabBar?.()?.setData?.({ active: 'profile' })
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
  /* ── 三层壳容器：纯结构分区，不带视觉样式；可配区后续整区替换为低代码组件，不影响业务芯布局 ── */
  &__shell-bottom { width: 100%; }
  /* 会员推广位插槽（OperationSlot 预留）：空占位零高度；
     配置内容注入后由低代码 OperationSlot 组件自带样式接管，色值一律走 --feige-* 变量 */
  &__shell-slot { min-height: 0; }
  /* 统计行（对标闲鱼）：收藏/关注/粉丝，对齐 body 28rpx 边距 */
  &__stats {
    display: flex;
    padding: 16rpx 0 8rpx;
  }
  &__stat {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 4rpx;
    transition: transform 120ms ease;
    &:active { transform: scale(0.97); }
  }
  &__stat-num {
    font-size: calc(34rpx * var(--feige-font-scale, 1));
    font-weight: 800;
    color: var(--feige-text);
  }
  &__stat-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 我的交易宫格（对标闲鱼）：4 列图标入口 */
  &__trade-grid {
    display: flex;
    padding: 8rpx 0 4rpx;
  }
  &__trade-item {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 10rpx;
    padding: 12rpx 0;
    transition: transform 120ms ease;
    &:active { transform: scale(0.97); }
  }
  &__trade-glyph { width: 44rpx; height: 44rpx; }
  &__trade-label { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__identity {
    display: flex;
    align-items: center;
    gap: 22rpx;
    padding: 20rpx 4rpx 0;
  }
  &__avatar {
    box-shadow: var(--feige-shadow-soft);
  }
  &__identity-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 12rpx; }
  &__nickname { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__tags { display: flex; gap: 10rpx; flex-wrap: wrap; }
  &__identity-actions { display: flex; flex-direction: column; gap: 10rpx; }
  /* 主行动（去认证）：CTA 蓝底白字胶囊，与 publish 发布键同口径 */
  &__identity-btn {
    height: 54rpx;
    line-height: 54rpx;
    background: var(--feige-cta);
    color: #ffffff;
    font-weight: 700;
    transition: transform 120ms ease;
    &:active { transform: scale(0.98); }
  }
  /* Threads 拍平：分区不做卡片容器，内容对齐 body 28rpx 边距，靠留白分隔 */
  &__card {
    padding: 8rpx 0;
    display: flex;
    flex-direction: column;
    gap: 16rpx;
  }
  &__card-head { display: flex; align-items: center; gap: 14rpx; }
  /* 卡片头图标：单色线性（无底色 chip），与全站图标语言一致 */
  &__card-glyph { width: 32rpx; height: 32rpx; }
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
    padding: 24rpx 0;
    &:last-child { border-bottom: 0; padding-bottom: 0; }
  }
  &__order-biz { width: 150rpx; color: var(--feige-text); font-weight: 600; }
  &__order-amount { font-weight: 700; color: var(--feige-text); }
  &__order-state { margin-left: auto; color: var(--feige-text-tertiary); font-size: calc(23rpx * var(--feige-font-scale, 1)); }
  &__muted { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 菜单行图标：单色线性裸图标（无 chip 底），尺寸对齐 cell 文字节奏；
     cell 上下内边距 24rpx、横向对齐 body 28rpx（不再二次缩进） */
  &__menu-glyph { width: 34rpx; height: 34rpx; }
  .feige-cell { padding: 24rpx 0; }
  .feige-cell__arrow { width: 26rpx; height: 26rpx; }
  /* 管理模式黄条：Threads 拍平风，不做浮层，就钉在页面顶部流内 */
  &__admin-banner {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 12rpx;
    padding: 14rpx 0;
    border-radius: 14rpx;
    background: #fef3c7;
    color: #92400e;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 700;
  }
  &__admin-banner-icon { width: 30rpx; height: 30rpx; }
  &__admin-cell { }
  /* 手写开关 pill：关=灰底灰钮，开=琥珀底（与黄条同色系）白钮右移 */
  &__admin-toggle {
    margin-left: auto; width: 84rpx; height: 48rpx; border-radius: 999rpx;
    background: var(--feige-border); padding: 4rpx; transition: background 160ms ease;
    &--on { background: #f59e0b; }
  }
  &__admin-toggle-knob {
    width: 40rpx; height: 40rpx; border-radius: 50%; background: #fff;
    box-shadow: 0 2rpx 6rpx rgba(0, 0, 0, 0.18); transition: transform 160ms ease;
  }
  &__admin-toggle--on &__admin-toggle-knob { transform: translateX(36rpx); }
  /* 账号受限状态卡：禁言=琥珀底（与管理黄条同色系但更重），拉黑=红底 */
  &__restrict-card {
    display: flex;
    flex-direction: column;
    gap: 6rpx;
    padding: 20rpx 24rpx;
    border-radius: 14rpx;
    background: #fef3c7;
    &--banned { background: #fee2e2; }
  }
  &__restrict-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 800; color: #92400e; }
  &__restrict-card--banned &__restrict-title { color: #b91c1c; }
  &__restrict-detail { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
}
</style>
