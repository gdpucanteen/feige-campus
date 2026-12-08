<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-profile feige-page">
    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-profile__body">
      <button v-if="sessionStore.authenticated" class="feige-pill"
        @tap="go('/v2/pages/sanctions/index')">{{ t('mini.sanctions.title') }}</button>
      <!-- 不设"管理模式"提示条：管理身份是后台配置的结果，不需要在个人页长期挂一块牌子向旁人昭示 -->

      <!-- 账号受限状态卡（被禁言本人视角）：me() 回填 mutedUntil 后由共享 store 驱动。 -->
      <view v-if="restriction.kind === 'MUTED'" class="v2-profile__restrict-card">
        <text class="v2-profile__restrict-title">{{ t('mini.profile.muted') }}</text>
        <text class="v2-profile__restrict-detail">{{ muteStatusText }}</text>
      </view>
      <view v-else-if="restriction.kind === 'BANNED'" class="v2-profile__restrict-card v2-profile__restrict-card--banned">
        <text class="v2-profile__restrict-title">{{ t('mini.profile.restricted') }}</text>
        <text class="v2-profile__restrict-detail">{{ t('mini.profile.contactSupport') }}</text>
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
        <FeigeAvatar class="v2-profile__avatar" :name="avatarInitial" :size="96" />
        <view class="v2-profile__identity-main">
          <text class="v2-profile__nickname">{{ user?.nickname || t('mini.profile.defaultNickname') }}</text>
          <view class="v2-profile__tags">
            <!-- 租户芯片：名称优先，退到「租户 <id>」；两样都没有就整枚不渲染，
                 别把「租户 -」这种占位当成学校名展示 -->
            <text v-if="campusBadgeVisible && (user?.tenantName || user?.tenantId)" class="feige-tag">{{ user?.tenantName || t('mini.profile.tenantPrefix', { id: user?.tenantId }) }}</text>
            <text class="feige-tag v2-profile__verification-tag" :class="verificationTone === 'ok' ? 'feige-tag--green' : 'feige-tag--orange'" @tap="openVerificationHistory">{{ verificationLabel }}</text>
          </view>
        </view>
        <view class="v2-profile__identity-actions">
          <button class="feige-pill v2-profile__identity-btn" @tap="toggleProfileEdit">
            {{ profileEditing ? t('mini.profile.cancelNicknameEdit') : t('mini.profile.editNickname') }}
          </button>
          <button
            v-if="verificationLabel !== t('mini.profile.verified')"
            class="feige-pill v2-profile__identity-btn"
            @tap="goAuth"
          >{{ t('mini.profile.verifyCta') }}</button>
        </view>
      </view>
      <view v-if="profileEditing" class="v2-profile__nickname-edit">
        <input v-model="profileDraft" maxlength="32" placeholder-class="feige-ph" cursor-spacing="20" :placeholder="t('mini.profile.nicknamePlaceholder')" @input="profileEditIdempotencyKey = ''" />
        <button class="feige-btn" :disabled="profileSaving || profileConflict" @tap="savePublicNickname">{{ profileSaving ? t('mini.profile.savingNickname') : t('mini.profile.saveNickname') }}</button>
        <text v-if="profileEditError" class="v2-profile__card-error">{{ profileEditError }}</text>
        <button v-if="profileConflict" class="feige-btn feige-btn--ghost" :disabled="profileSaving" @tap="reloadPublicProfile">{{ t('mini.common.reload') }}</button>
        <button v-if="profileRemedy" class="feige-btn feige-btn--ghost" @tap="go(profileRemedy.url)">{{ profileRemedy.label }}</button>
      </view>

      <!-- 账号 ID（中转交接用）：骑手之间转单要输入对方账号 ID，本人可在此复制后发给同事。 -->
      <view v-if="user?.userId" class="v2-profile__account-id" @tap="copyAccountId">
        <text class="v2-profile__account-id-label">{{ t('mini.profile.accountIdLabel') }}</text>
        <text class="v2-profile__account-id-value">{{ user.userId }}</text>
        <text class="v2-profile__account-id-copy">{{ t('mini.profile.accountIdCopy') }}</text>
      </view>

      <!-- 统计行（对标闲鱼：收藏/关注/粉丝），点击进各自列表；加载失败显示 — 不编造 0 -->
      <view class="v2-profile__stats">
        <view class="v2-profile__stat" @tap="go('/v2/pages-trade/favorites/index')">
          <text class="v2-profile__stat-num feige-num">{{ favoriteCount ?? '—' }}</text>
          <text class="v2-profile__stat-label">{{ t('mini.profile.statFavorites') }}</text>
        </view>
        <view class="v2-profile__stat" @tap="goFollows('FOLLOWING')">
          <text class="v2-profile__stat-num feige-num">{{ followingCount ?? '—' }}</text>
          <text class="v2-profile__stat-label">{{ t('mini.profile.statFollowing') }}</text>
        </view>
        <view class="v2-profile__stat" @tap="goFollows('FOLLOWERS')">
          <text class="v2-profile__stat-num feige-num">{{ followersCount ?? '—' }}</text>
          <text class="v2-profile__stat-label">{{ t('mini.profile.statFollowers') }}</text>
        </view>
      </view>
      <!-- /① 顶部壳（身份卡 + 统计行 结束） -->

      <!-- ── ② 业务芯（硬编码，不动）：交易宫格 + 最近订单 + 功能菜单列表 ── -->
      <!-- 我的交易宫格（对标闲鱼"我的交易"）：发布 / 卖出 / 买入 / 在售 -->
      <view class="feige-card v2-profile__card">
        <view class="v2-profile__card-head">
          <text class="v2-profile__card-title">{{ t('mini.profile.tradeTitle') }}</text>
        </view>
        <view class="v2-profile__trade-grid">
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/listing-publish/index')">
            <view class="feige-i feige-i-tag-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">{{ t('mini.profile.tradePublished') }}</text>
          </view>
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/secondhand-order/index?tab=SELLER')">
            <view class="feige-i feige-i-receipt-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">{{ t('mini.profile.tradeSold') }}</text>
          </view>
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/secondhand-order/index?tab=BUYER')">
            <view class="feige-i feige-i-box-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">{{ t('mini.profile.tradeBought') }}</text>
          </view>
          <view class="v2-profile__trade-item" @tap="go('/v2/pages-trade/secondhand-order/index?tab=MINE')">
            <view class="feige-i feige-i-star-gray v2-profile__trade-glyph" />
            <text class="v2-profile__trade-label">{{ t('mini.profile.tradeOnSale') }}</text>
          </view>
        </view>
      </view>
      <view v-if="sessionStore.authenticated" class="feige-cell v2-profile__menu-row"
        @tap="go('/v2/pages-trade/legacy-comments/index')">
        <view class="feige-i feige-i-message-gray v2-profile__menu-glyph" />
        <text class="feige-cell__label">{{ t('mini.legacyComments.title') }}</text>
        <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
      </view>
      <view v-if="sessionStore.authenticated" class="feige-cell v2-profile__menu-row"
        @tap="go('/v2/pages-trade/legacy-forum-comments/index')">
        <view class="feige-i feige-i-message-gray v2-profile__menu-glyph" />
        <text class="feige-cell__label">{{ t('mini.legacyForumComments.title') }}</text>
        <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
      </view>

      <!-- 最近订单卡：只读列表，空/错各自如实 -->
      <view class="feige-card v2-profile__card">
        <view class="v2-profile__card-head">
          <view class="feige-i feige-i-receipt-gray v2-profile__card-glyph" />
          <text class="v2-profile__card-title">{{ t('mini.profile.recentOrders') }}</text>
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
            <text class="v2-profile__order-state">{{ orderStatusLabel(order.status) }}</text>
          </view>
        </view>
        <view v-else-if="!paymentsError" class="v2-profile__muted">{{ t('mini.profile.noOrders') }}</view>
      </view>

      <!-- 功能入口：默认按“交易 / 跑腿 / 内容 / 账号”分组渲染成图标矩阵；
           旧单列（23 行）由后台 profile.menuLayout=0 保留。入口集合与目标页同源，换版式不改语义 -->
      <view v-if="menuLayout === 'list'" class="feige-cells">
        <view v-for="entry in menuEntries" :key="entry.key" class="feige-cell v2-profile__menu-row" @tap="go(entry.url)">
          <view class="feige-i v2-profile__menu-glyph" :class="entry.icon" />
          <text class="feige-cell__label">{{ entry.label || t(entry.labelKey) }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
      </view>
      <view v-else class="v2-profile__menu" :class="`v2-profile__menu--${menuLayout}`">
        <view
          v-for="group in menuGroups"
          :key="group.key"
          class="feige-card v2-profile__card v2-profile__menu-card"
          :class="`v2-profile__menu-card--${group.key}`"
        >
          <view class="v2-profile__card-head">
            <view class="v2-profile__menu-dot" />
            <text class="v2-profile__card-title">{{ t(group.titleKey) }}</text>
            <text class="v2-profile__menu-count">{{ group.entries.length }}</text>
          </view>
          <view class="v2-profile__menu-grid" :class="`v2-profile__menu-grid--${menuLayout}`">
            <view
              v-for="(entry, index) in group.entries"
              :key="entry.key"
              class="v2-profile__menu-tile"
              :class="[
                `v2-profile__menu-tile--${menuLayout}`,
                `v2-profile__menu-tile--${group.key}`,
                { 'v2-profile__menu-tile--hero': menuLayout === 'mosaic' && index === 0 },
              ]"
              @tap="go(entry.url)"
            >
              <view class="v2-profile__menu-disc">
                <view class="feige-i v2-profile__menu-tile-icon" :class="entry.icon" />
              </view>
              <text class="v2-profile__menu-tile-label">{{ entry.label || t(entry.labelKey) }}</text>
              <view
                v-if="menuLayout === 'bento' || menuLayout === 'mosaic'"
                class="feige-cell__arrow feige-i feige-i-chevron-grayLight"
              />
            </view>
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
            <text class="v2-profile__card-title">{{ t('mini.profile.walletTitle') }}</text>
            <text class="v2-profile__card-link feige-press" @tap.stop="openWallet">{{ t('mini.profile.walletLink') }}</text>
            <text v-if="walletError" class="v2-profile__card-error">{{ walletError }}</text>
          </view>
          <view v-if="wallet" class="v2-profile__wallet">
            <view class="v2-profile__amount">
              <text class="v2-profile__amount-value feige-num">{{ formatMoney(wallet.availableAmountMinor, wallet.currency) }}</text>
              <text class="v2-profile__amount-label">{{ t('mini.profile.walletAvailable') }}</text>
            </view>
            <view class="v2-profile__amount">
              <text class="v2-profile__amount-value feige-num">{{ formatMoney(wallet.frozenAmountMinor, wallet.currency) }}</text>
              <text class="v2-profile__amount-label">{{ t('mini.profile.walletFrozen') }}</text>
            </view>
          </view>
          <view v-else-if="!walletError" class="v2-profile__muted">{{ t('mini.profile.walletNotOpened') }}</view>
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
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { syncTabBar } from '../../shared/tabbar-sync'

/**
 * V2 平行实现：个人中心（身份 + 钱包 + 最近订单）。
 * 聚合页的降级口径：me() 是页面主态（失败整页 error）；钱包/认证/订单是分区事实，
 * 各自失败只在自己的卡片显示稳定错误文案，不拖垮整页——一份数据失败不该隐藏其它事实。
 * 钱包 404（未开户）与认证 404（未提交）都是合法业务状态，不渲染为错误。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { listFavoriteFolders, listFollows } from '../../services/api/content'
import { getWallet, listPayments, type PaymentOrder, type WalletAccount } from '../../services/api/money'
import { me, myVerification, getProfilePrivacy, getMyPublicProfile, updateMyPublicProfile, type MyPublicProfile } from '../../services/api/identity'
import { copyTextWithToast } from '../../shared/clipboard'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { errorTextOf, formatMoney, describePageError, schoolActionRemedy, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'
import FeigeAvatar from '../shared/FeigeAvatar.vue'
import { setAdminRole } from '../shared/admin-mode'
import { accountRestriction, alertAccountRestrictionOnEnter, applyRestrictionFromProfile, formatMuteRemaining } from '../shared/account-restriction'
// R-15 第二刀：登录态只读消费 session store（不写 storage、不改变数据获取逻辑）。
import { forumDraftScope, forumWriteOptions } from '../../stores/forum-draft-owner'
import { useSessionStore } from '../../stores/session'
import { buildProfileMenuView } from './profile-menu'
import { loadProfileMenuConfig, parseProfileMenuLayout, profileMenuLayout, type ProfileMenuLayout } from './profile-layout'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.tpl.profile')
const sessionStore = useSessionStore()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// 功能入口版式：查询串只用于调试预览；正常进页跟随后台 profile.menuLayout。
const previewMenuLayout = parseProfileMenuLayout(Taro.getCurrentInstance?.()?.router?.params?.menuLayout)
const remoteMenuLayout = ref<ProfileMenuLayout>(profileMenuLayout())
const remoteMenuItems = ref<Parameters<typeof buildProfileMenuView>[0]>(null)
const menuLayout = computed(() => previewMenuLayout ?? remoteMenuLayout.value)
// 后台低代码编辑器编排的入口（顺序/文案/目标页/分组）；未配置时回落内置 23 项。
const menuView = computed(() => buildProfileMenuView(remoteMenuItems.value))
const menuGroups = computed(() => menuView.value.groups)
const menuEntries = computed(() => menuView.value.entries)

const BIZ_LABELS: Record<string, string> = {
  get WALLET_TOP_UP() { return t('mini.enums.data.top-up') },
  get VIP() { return t('mini.enums.data.membership') },
  get AI_TOKEN() { return t('mini.enums.data.ai-credits') },
  get SCORE_REDEEM() { return t('mini.enums.data.points-redemption') },
  get TIP() { return t('mini.enums.data.tip') },
  get ERRAND() { return t('mini.enums.data.errand') },
  get SECONDHAND() { return t('mini.enums.data.secondhand') },
  get ACTIVITY() { return t('mini.enums.data.event') },
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const user = ref<CurrentUser | null>(null)
const publicProfile = ref<MyPublicProfile | null>(null)
const profileEditing = ref(false)
const profileDraft = ref('')
const profileSaving = ref(false)
const profileEditError = ref('')
let profileEditIdempotencyKey = ''
let ownerSession = forumDraftScope().session
let loadGeneration = 0
let editGeneration = 0
const profileConflict = ref(false)
const profileRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)

function syncOwner(): boolean {
  const current = forumDraftScope().session
  if (ownerSession === current) return false
  ownerSession = current
  loadGeneration++
  editGeneration++
  user.value = null
  publicProfile.value = null
  profileEditing.value = false
  profileSaving.value = false
  profileDraft.value = ''
  profileEditIdempotencyKey = ''
  profileEditError.value = ''
  profileConflict.value = false
  profileRemedy.value = null
  wallet.value = null
  payments.value = []
  verification.value = null
  favoriteCount.value = followingCount.value = followersCount.value = null
  return true
}

function refreshOwner(): void {
  if (syncOwner()) void load()
}

function currentEdit(generation: number, session: string): boolean {
  refreshOwner()
  return !!session && generation === editGeneration && profileEditing.value && ownerSession === session
}
const verification = ref<StudentVerification | null>(null)
const verificationAbsent = ref(false)
const wallet = ref<WalletAccount | null>(null)
const walletError = ref('')
const walletEntryVisible = ref(true)
const campusBadgeVisible = ref(true)
const payments = ref<PaymentOrder[]>([])
const paymentsError = ref('')

const avatarInitial = computed(() => (user.value?.nickname || '?').slice(0, 1))

const VERIFICATION_LABELS: Record<string, string> = {
  UNVERIFIED: 'mini.profile.verification.UNVERIFIED',
  PENDING: 'mini.profile.verification.PENDING',
  VERIFIED: 'mini.profile.verification.VERIFIED',
  REJECTED: 'mini.profile.verification.REJECTED',
  EXPIRED: 'mini.profile.verification.EXPIRED',
  REVOKED: 'mini.profile.verification.REVOKED',
}

const verificationLabel = computed(() => {
  // 认证状态一律渲染当前语言的文案，绝不把英文枚举原样透给用户
  if (verificationAbsent.value) return t('mini.profile.verification.UNVERIFIED')
  const key = VERIFICATION_LABELS[verification.value?.status ?? user.value?.verification ?? '']
    ?? VERIFICATION_LABELS[user.value?.verification ?? '']
    ?? 'mini.profile.verification.UNVERIFIED'
  return t(key)
})

const verificationTone = computed(() => (verificationLabel.value === t('mini.profile.verification.VERIFIED') ? 'ok' : 'warn'))

// ---------- 管理视角（身份驱动）：管理员打开即管，无需手动开关（2026-11-01 PM 审查改造） ----------
// 管理能力不再从角色推导：本页不提供管理入口（后台授权后靠长按使用），故无需本地判定。


// ---------- 账号受限状态（被禁言本人视角；me() 回填后由共享 store 驱动） ----------
const restriction = accountRestriction
const muteStatusText = computed(() => {
  if (restriction.value.kind !== 'MUTED') return ''
  const remaining = formatMuteRemaining(restriction.value.muteExpiresAt)
  return remaining ? t('mini.profile.muteRemaining', { remaining }) : t('mini.profile.mutedForever')
})

function bizLabel(bizType: string): string {
  return BIZ_LABELS[bizType] ?? bizType
}

/**
 * 最近订单的支付状态文案（7.补.80）。
 *
 * 模板原先直接渲染 `{{ order.status }}`，数据态实拍里会露出 `PAID` / `SHIPPED` 这种原始枚举，
 * 与「支付记录」页（pages-trade/payments 有 STATUS_LABELS）中文口径不一致。
 * 这里复用同一批 i18n 键（mini.payments.status.*），枚举新增时只补键不改代码；未知值兜底回原值，不显示空白。
 */
const ORDER_STATUS_KEYS: Record<string, string> = {
  CREATED: 'mini.payments.status.created',
  PAYING: 'mini.payments.status.paying',
  SUCCEEDED: 'mini.payments.status.succeeded',
  FAILED: 'mini.payments.status.failed',
  CLOSED: 'mini.payments.status.closed',
  REFUNDED: 'mini.payments.status.refunded',
  PARTIAL_REFUNDED: 'mini.payments.status.partialRefunded',
}

function orderStatusLabel(status: string): string {
  const key = ORDER_STATUS_KEYS[status]
  return key ? t(key) : status
}

/** 复制本人账号 ID（中转交接时发给对方骑手）。 */
async function copyAccountId(): Promise<void> {
  const id = user.value?.userId
  if (!id) return
  await copyTextWithToast(id, t('mini.profile.accountIdCopied'))
}

function goAuth(): void {
  Taro.navigateTo({ url: '/v2/pages/auth/index' })
}

/** 认证标签进认证中心：被拒/被撤销时用户需要看到具体原因，而不是只有 profile 上变色的一行字。 */
function openVerificationHistory(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/verification/index' })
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

async function loadSections(current: () => boolean): Promise<void> {
  walletError.value = ''
  paymentsError.value = ''
  const results = await Promise.allSettled([
    getWallet(),
    listPayments({ limit: 5 }),
    getProfilePrivacy(),
  ])
  if (!current()) return
  const walletResult = results[0]
  const paymentsResult = results[1]
  const privacyResult = results[2]
  if (privacyResult.status === 'fulfilled') {
    // 隐私开关消费点：showWalletEntry / showCampusBadge=false 时对应展示位不渲染
    walletEntryVisible.value = privacyResult.value.showWalletEntry !== false
    campusBadgeVisible.value = privacyResult.value.showCampusBadge !== false
  } else {
    walletEntryVisible.value = true
    campusBadgeVisible.value = true
  }
  if (walletResult.status === 'fulfilled') {
    wallet.value = walletResult.value
  } else {
    wallet.value = null
    // 未开户（RESOURCE_NOT_FOUND 404）不是错误：文案引导而非告警
    walletError.value = walletResult.reason instanceof V2ApiError && walletResult.reason.httpStatus === 404
      ? ''
      : errorTextOf(walletResult.reason, t('mini.profile.errorWallet'))
  }
  if (paymentsResult.status === 'fulfilled') {
    payments.value = paymentsResult.value.items
  } else {
    payments.value = []
    paymentsError.value = errorTextOf(paymentsResult.reason, t('mini.profile.errorOrders'))
  }
}

async function loadVerification(current: () => boolean): Promise<void> {
  verificationAbsent.value = false
  verification.value = null
  try {
    const result = await myVerification()
    if (current()) verification.value = result
  } catch (cause) {
    // 从未提交过认证：404 是业务事实，引导条已由 verificationLabel 呈现
    if (!current()) return
    verificationAbsent.value = cause instanceof V2ApiError && cause.httpStatus === 404
  }
}

async function load(options?: { silent?: boolean }): Promise<void> {
  const changedOwner = syncOwner()
  const generation = ++loadGeneration
  const session = ownerSession
  const current = () => generation === loadGeneration && session === forumDraftScope().session
  const silent = !changedOwner && options?.silent === true
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  try {
    const profile = await me()
    if (!current()) return
    user.value = profile
    try {
      const view = await getMyPublicProfile({ skipCache: true })
      if (!current()) return
      if (!profileEditing.value && view.userId === profile.userId) publicProfile.value = view
    } catch {
      if (!current()) return
      if (!profileEditing.value) publicProfile.value = null
    }
    applyRestrictionFromProfile(profile)
    // 管理视角由服务端角色直接驱动：管理员打开即管，普通用户/角色被回收自动关闭（2026-11-01 改造）
    setAdminRole(user.value.role)
    // 被拉黑用户进任意页面都弹窗（每会话一次，模块内去重）。
    // R-15 第二刀：只读消费 session store 的登录态——me() 成功即已登录场景下行为不变，
    // 未登录（如测试桩/异常）不弹“受限”提示（受限弹窗只对已登录用户有意义）。
    sessionStore.syncFromStorage()
    if (sessionStore.authenticated) alertAccountRestrictionOnEnter()
    await Promise.allSettled([loadVerification(current), loadSections(current), loadTradeStats(current)])
    if (current()) state.value = 'success'
  } catch (cause) {
    if (current() && !silent) {
      const info = describePageError(cause, t('mini.profile.errorLoad'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

function toggleProfileEdit(): void {
  if (syncOwner()) { void load(); return }
  editGeneration++
  profileConflict.value = false
  profileRemedy.value = null
  profileSaving.value = false
  profileEditing.value = !profileEditing.value
  profileEditError.value = ''
  profileEditIdempotencyKey = ''
  if (profileEditing.value) profileDraft.value = publicProfile.value?.displayName ?? user.value?.nickname ?? ''
}

async function savePublicNickname(): Promise<void> {
  const session = ownerSession
  const generation = editGeneration
  const current = () => currentEdit(generation, session)
  if (!current() || !publicProfile.value || profileSaving.value || profileConflict.value) return
  if (!profileEditIdempotencyKey) {
    profileEditIdempotencyKey = `profile-${Date.now()}-${Math.random().toString(36).slice(2, 12)}`
  }
  profileSaving.value = true
  profileEditError.value = ''
  try {
    const updated = await updateMyPublicProfile({ displayName: profileDraft.value, expectedVersion: publicProfile.value.version }, {
      idempotencyKey: profileEditIdempotencyKey,
      ...forumWriteOptions(current),
      skipRetry: false,
    })
    if (!current() || updated.userId !== user.value?.userId) return
    publicProfile.value = updated
    if (user.value) user.value = { ...user.value, nickname: updated.displayName }
    profileEditing.value = false
    profileEditIdempotencyKey = ''
  } catch (cause) {
    if (!current()) return
    profileConflict.value = cause instanceof V2ApiError && cause.code === 'OPTIMISTIC_LOCK_CONFLICT'
    profileRemedy.value = schoolActionRemedy(cause)
    profileEditError.value = errorTextOf(cause, t('mini.profile.nicknameSaveFailed'))
  } finally {
    if (generation === editGeneration) profileSaving.value = false
  }
}

async function reloadPublicProfile(): Promise<void> {
  const generation = editGeneration
  const session = ownerSession
  const current = () => currentEdit(generation, session)
  if (!current() || profileSaving.value) return
  profileSaving.value = true
  try {
    const latest = await getMyPublicProfile({ skipCache: true, ...forumWriteOptions(current) })
    if (!current() || latest.userId !== user.value?.userId) return
    publicProfile.value = latest
    profileConflict.value = false
    profileEditError.value = ''
    profileEditIdempotencyKey = ''
  } catch (cause) {
    if (current()) profileEditError.value = errorTextOf(cause, t('mini.profile.errorLoad'))
  } finally {
    if (generation === editGeneration) profileSaving.value = false
  }
}

// ---------- 二手对标：统计行（收藏/关注/粉丝），失败显示 — 不编造 0 ----------
const favoriteCount = ref<number | null>(null)
const followingCount = ref<number | null>(null)
const followersCount = ref<number | null>(null)

async function loadTradeStats(current: () => boolean): Promise<void> {
  const userId = user.value?.userId
  if (!userId) return
  // 关注/粉丝只取计数：走契约 FollowListResponse.total（论坛 P3-8 补的必填真实总数），
  // limit 取 1 即可——此前按一页 items 长度近似，超过一页就被压成 99。
  const [fav, following, followers] = await Promise.allSettled([
    listFavoriteFolders({ limit: 50 }),
    listFollows({ userId, relation: 'FOLLOWING', limit: 1 }),
    listFollows({ userId, relation: 'FOLLOWERS', limit: 1 }),
  ])
  if (!current()) return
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
  campusBadgeVisible,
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
  muteStatusText,
})

onUnmounted(() => {
  loadGeneration++
  editGeneration++
  if (typeof window !== 'undefined') window.removeEventListener('storage', refreshOwner)
})

onMounted(() => {
  if (typeof window !== 'undefined') window.addEventListener('storage', refreshOwner)
  void loadProfileMenuConfig().then((config) => {
    remoteMenuLayout.value = config.layout
    remoteMenuItems.value = config.items
  })
  void load()
})

// tab 页切回静默刷新：认证完成/钱包变动后回到"我的"立即看到新事实，不闪整页 loading
useDidShow(() => {
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})
// 自定义 tabBar 同步（weapp）：槽位 + 色板（换皮肤后回来要跟着变）
useDidShow(() => {
  syncTabBar('profile')
})
</script>

<style lang="scss">
.v2-profile {
  min-height: 100ah;
  min-height: 100dvh;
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
    font-size: calc(36rpx * var(--feige-font-scale, 1));
    font-weight: 800;
    color: var(--feige-text);
  }
  &__stat-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 账号 ID（中转交接用）：骑手把 ID 发给同事，对方在跑腿单里发起交接。 */
  &__account-id {
    display: flex;
    align-items: center;
    gap: 12rpx;
    margin-top: 4rpx;
  }
  &__account-id-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__account-id-value {
    flex: 1;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    word-break: break-all;
  }
  &__account-id-copy { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary, #000000); }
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
  &__trade-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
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
  &__nickname { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__tags { display: flex; gap: 10rpx; flex-wrap: wrap; }
  &__identity-actions { display: flex; flex-direction: column; gap: 10rpx; }
  /* 主行动（去认证）：CTA 蓝底白字胶囊，与 publish 发布键同口径 */
  &__identity-btn {
    height: 54rpx;
    line-height: 54rpx;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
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
  &__card-link { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__card-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__wallet { display: flex; gap: 24rpx; flex-wrap: wrap; }
  &__amount { display: flex; flex-direction: column; gap: 4rpx; min-width: 140rpx; }
  &__amount-value { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__amount-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__orders { display: flex; flex-direction: column; }
  &__order {
    display: flex;
    align-items: center;
    gap: 16rpx;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    padding: 24rpx 0;
    &:last-child { border-bottom: 0; padding-bottom: 0; }
  }
  &__order-biz { width: 150rpx; flex: none; color: var(--feige-text); font-weight: 600; }
  /* 金额列右对齐：金额位数不同（¥8.00 / ¥129.00 / ¥500.00）时左对齐会让右缘犬牙交错，
     数字列按财务口径统一右对齐；状态列固定宽再右对齐，整列与右缘齐平。 */
  &__order-amount { flex: 1; min-width: 0; text-align: right; font-weight: 700; color: var(--feige-text); }
  &__order-state { flex: none; min-width: 132rpx; text-align: right; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__muted { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 菜单行图标：单色线性裸图标（无 chip 底），尺寸对齐 cell 文字节奏；
     cell 上下内边距 24rpx、横向对齐 body 28rpx（不再二次缩进） */
  &__menu-glyph { width: 34rpx; height: 34rpx; }
  /* 功能矩阵：分组卡片 + 4 列宫格（默认）/ 2 列横卡 / 5 列 Dock。
     圆底盘只为图标提供锚点，不抢文字；bento 的底块用 surface-muted，暗色自动跟随。 */
  &__menu { display: flex; flex-direction: column; gap: 18rpx; }
  &__menu-card { gap: 4rpx; }
  &__menu-grid { display: grid; }
  &__menu-grid--grid { grid-template-columns: repeat(4, minmax(0, 1fr)); column-gap: 6rpx; }
  &__menu-grid--bento { grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 16rpx; row-gap: 14rpx; }
  &__menu-grid--dock { grid-template-columns: repeat(5, minmax(0, 1fr)); column-gap: 2rpx; }
  &__menu-tile {
    min-width: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 10rpx;
    padding: 14rpx 2rpx;
    border-radius: 16rpx;
    transition: transform 120ms ease, background-color 120ms ease;
    &:active { transform: scale(0.97); background: var(--feige-surface-muted); }
  }
  &__menu-tile--bento {
    flex-direction: row;
    justify-content: flex-start;
    gap: 14rpx;
    padding: 18rpx 16rpx;
    background: var(--feige-surface-muted);
  }
  &__menu-disc {
    width: 64rpx;
    height: 64rpx;
    flex: none;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 50%;
    background: var(--feige-primary-soft);
  }
  &__menu-tile--bento &__menu-disc { width: 56rpx; height: 56rpx; }
  &__menu-tile--dock &__menu-disc { width: 60rpx; height: 60rpx; }
  &__menu-tile-icon { width: 38rpx; height: 38rpx; }
  /* 入口名允许两行：4/5 列窄格放不下 6 个字以上时换行而不是直接截成一条；
     仍超出两行才省略，保证每块高度可控、不把整组卡片拉成长短不一。 */
  &__menu-tile-label {
    max-width: 100%;
    min-width: 0;
    overflow: hidden;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    text-wrap: balance;
    word-break: break-word;
    overflow-wrap: anywhere;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    line-height: 1.35;
    color: var(--feige-text);
    text-align: center;
  }
  &__menu-tile--bento &__menu-tile-label { flex: 1; text-align: left; font-weight: 600; }
  &__menu-tile--bento .feige-cell__arrow { width: 26rpx; height: 26rpx; }

  /* 分组头：彩色圆点 + 数量胶囊。颜色只在“点/图标底”上，正文仍走黑白，不把页面做成调色盘。 */
  &__menu-dot { width: 12rpx; height: 12rpx; flex: none; border-radius: 50%; }
  &__menu-count {
    flex: none;
    min-width: 44rpx;
    height: 34rpx;
    line-height: 34rpx;
    padding: 0 12rpx;
    border-radius: 17rpx;
    background: var(--feige-surface-muted);
    color: var(--feige-text-tertiary);
    font-size: calc(20rpx * var(--feige-font-scale, 1));
    text-align: center;
  }
  &__menu-card--trade &__menu-dot { background: var(--feige-dot-trade); }
  &__menu-card--errand &__menu-dot { background: var(--feige-dot-errand); }
  &__menu-card--content &__menu-dot { background: var(--feige-dot-content); }
  &__menu-card--account &__menu-dot { background: var(--feige-dot-account); }

  /* 图标底盘按分组着色：半透明叠在 surface 上，浅色是淡彩、深色自动压暗，不写死浅色值。 */
  &__menu-tile--trade &__menu-disc { background: rgba(245, 158, 11, 0.16); }
  &__menu-tile--errand &__menu-disc { background: rgba(59, 130, 246, 0.14); }
  &__menu-tile--content &__menu-disc { background: rgba(139, 92, 246, 0.14); }
  &__menu-tile--account &__menu-disc { background: rgba(16, 185, 129, 0.14); }

  /* 版式 4：3 列彩色图标卡。更大图标 + 独立卡片，比 4 列裸图标更有“应用面板”的实体感。 */
  &__menu-grid--tiles { grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14rpx; }
  &__menu-tile--tiles {
    min-height: 116rpx;
    padding: 18rpx 12rpx 16rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-hairline);
    border-radius: 22rpx;
    box-shadow: 0 8rpx 22rpx rgba(15, 23, 42, 0.05);
  }
  &__menu-tile--tiles &__menu-disc { width: 72rpx; height: 72rpx; border-radius: 20rpx; }
  &__menu-tile--tiles &__menu-tile-icon { width: 42rpx; height: 42rpx; }
  &__menu-tile--tiles &__menu-tile-label { font-weight: 600; }

  /* 版式 5：2 列拼图 Bento。每组第一项横跨两列做 hero，其余收成小卡，制造主次而不是平均铺满。 */
  &__menu-grid--mosaic { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; }
  &__menu-tile--mosaic {
    min-height: 96rpx;
    flex-direction: row;
    justify-content: flex-start;
    gap: 12rpx;
    padding: 16rpx 14rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-hairline);
    border-radius: 22rpx;
    box-shadow: 0 8rpx 20rpx rgba(15, 23, 42, 0.04);
  }
  &__menu-tile--mosaic &__menu-tile-label { flex: 1; text-align: left; font-weight: 600; }
  &__menu-tile--mosaic .feige-cell__arrow { width: 26rpx; height: 26rpx; }
  &__menu-tile--hero {
    grid-column: span 2;
    min-height: 132rpx;
    padding: 22rpx 20rpx;
    border: 0;
    box-shadow: 0 14rpx 30rpx rgba(15, 23, 42, 0.08);
  }
  &__menu-tile--hero &__menu-disc { width: 82rpx; height: 82rpx; background: var(--feige-surface); }
  &__menu-tile--hero &__menu-tile-icon { width: 46rpx; height: 46rpx; }
  &__menu-tile--hero &__menu-tile-label {
    flex: 1;
    text-align: left;
    font-size: calc(30rpx * var(--feige-font-scale, 1));
    font-weight: 800;
  }
  &__menu-tile--hero.v2-profile__menu-tile--trade { background: linear-gradient(135deg, rgba(245, 158, 11, 0.24), rgba(245, 158, 11, 0.06)); }
  &__menu-tile--hero.v2-profile__menu-tile--errand { background: linear-gradient(135deg, rgba(59, 130, 246, 0.22), rgba(59, 130, 246, 0.05)); }
  &__menu-tile--hero.v2-profile__menu-tile--content { background: linear-gradient(135deg, rgba(139, 92, 246, 0.22), rgba(139, 92, 246, 0.05)); }
  &__menu-tile--hero.v2-profile__menu-tile--account { background: linear-gradient(135deg, rgba(16, 185, 129, 0.22), rgba(16, 185, 129, 0.05)); }

  /* 版式 6：分组柔光面板。发丝边 + 柔和外阴影 + 半透明图标底，比纯白裸图标多一层“玻璃卡片”的层次。 */
  &__menu--glass { gap: 16rpx; }
  &__menu--glass &__menu-card {
    padding: 20rpx 18rpx 22rpx;
    border-radius: 30rpx;
    border: 1rpx solid var(--feige-surface-muted);
    background: linear-gradient(160deg, var(--feige-surface) 0%, var(--feige-surface-muted) 100%);
    box-shadow: 0 18rpx 40rpx rgba(15, 23, 42, 0.08), inset 0 1rpx 0 rgba(255, 255, 255, 0.7);
  }
  &__menu-grid--glass { grid-template-columns: repeat(4, minmax(0, 1fr)); column-gap: 4rpx; row-gap: 8rpx; }
  &__menu-tile--glass { padding: 12rpx 2rpx; }
  &__menu-tile--glass &__menu-disc {
    width: 66rpx;
    height: 66rpx;
    background: var(--feige-surface);
    box-shadow: 0 6rpx 16rpx rgba(15, 23, 42, 0.08);
  }

  .feige-cell { padding: 24rpx 0; }
  .feige-cell__arrow { width: 26rpx; height: 26rpx; }
  /* 旧单列与宫格保持同一口径：后台改名最多两行再省略，不把长名字挤成一行孤字。 */
  &__menu-row .feige-cell__label {
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    text-wrap: balance;
    word-break: break-word;
    overflow-wrap: anywhere;
    line-height: 1.35;
  }
  /* 管理模式黄条：Threads 拍平风，不做浮层，就钉在页面顶部流内 */
  &__admin-banner {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 12rpx;
    padding: 14rpx 0;
    border-radius: 14rpx;
    background: var(--feige-warning-bg);
    color: var(--feige-warning);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 700;
  }
  &__admin-banner-icon { width: 30rpx; height: 30rpx; }
  /* 管理模式开关已废除（2026-11-01 身份驱动改造）：开关 pill 样式一并移除 */
  /* 账号受限状态卡：禁言=琥珀底（与管理黄条同色系但更重），拉黑=红底 */
  &__restrict-card {
    display: flex;
    flex-direction: column;
    gap: 6rpx;
    padding: 20rpx 24rpx;
    border-radius: 14rpx;
    background: var(--feige-warning-bg);
    &--banned { background: var(--feige-danger-bg); }
  }
  &__restrict-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-warning); }
  &__restrict-card--banned &__restrict-title { color: var(--feige-danger-text); }
  &__restrict-detail { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
}
</style>
