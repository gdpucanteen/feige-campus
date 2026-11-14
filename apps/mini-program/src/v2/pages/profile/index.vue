<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-profile feige-page">
    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-profile__body">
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
          <button
            v-if="verificationLabel !== t('mini.profile.verified')"
            class="feige-pill v2-profile__identity-btn"
            @tap="goAuth"
          >{{ t('mini.profile.verifyCta') }}</button>
        </view>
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

      <!-- 功能入口：单色线性图标（与全站图标语言一致，Threads 式极简）；每个入口指向的消费端页面由对应功能提供；入口存在而页面缺失视为缺陷 -->
      <view class="feige-cells">
        <view class="feige-cell" @tap="go('/v2/pages-trade/notifications/index')">
          <view class="feige-i feige-i-bell-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.notifications') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 作者中心：审核中/未通过/驳回原因/重新提交，发帖闭环的消费端 -->
        <view class="feige-cell" @tap="go('/v2/pages/my-posts/index')">
          <view class="feige-i feige-i-receipt-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.myPosts.title') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 微信订阅消息管理（一次性授权重新触发）：与站内通知设置互补，不与"法律与账号"卡片冲突 -->
        <view class="feige-cell" @tap="go('/v2/pages/subscribe-manage/index')">
          <view class="feige-i feige-i-bell-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.subscribe.entryTitle') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/campus/index')">
          <view class="feige-i feige-i-building-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.campusFeed') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/favorites/index')">
          <view class="feige-i feige-i-star-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.statFavorites') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- P2-1 我的关注卖家：二手卖家关注列表（区别于论坛关注/粉丝） -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/followed-sellers/index')">
          <view class="feige-i feige-i-star-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.secondhandV2.myFollowedSellers') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- P2-2 浏览足迹：二手商品浏览历史，可清空 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/browse-history/index')">
          <view class="feige-i feige-i-receipt-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.secondhandV2.browseHistory') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/membership/index')">
          <view class="feige-i feige-i-crown-gold v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.membership') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- V112 成长体系：积分/等级/签到/好评率聚合入口 -->
        <view class="feige-cell" @tap="go('/v2/pages/growth/index')">
          <view class="feige-i feige-i-star-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.growth.title') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/listing-publish/index')">
          <view class="feige-i feige-i-tag-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.publishSecondhand') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/rider-onboarding/index')">
          <view class="feige-i feige-i-box-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.riderOnboarding') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 骑手收益（2026-10-28）：可提现余额 + 配送明细 + 提现记录；未入驻骑手进入后看到的是空态 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/rider-earnings/index')">
          <view class="feige-i feige-i-receipt-indigo v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.errandEarnings.pageTitle') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 定向邀约（V175）：后台点名请我接的单；没人请我时是空态，不占用额外入口 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/rider-invites/index')">
          <view class="feige-i feige-i-send-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.riderInvites') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 校园跑腿产品入口（F1 顶部减法）：信息流四宫格撤下后，跑腿的正式入口在"我的"；
             跑腿是独立产品线（下单/接单/骑手），不该占据信息流顶部的常驻卡位 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/errand-order/index')">
          <view class="feige-i feige-i-send-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.errand') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 地址簿（V70）：跑腿取送/二手自取共用的常用地址管理 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/address-book/index')">
          <view class="feige-i feige-i-home-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.addressBook') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages-trade/offers/index')">
          <view class="feige-i feige-i-tag-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.myOffers') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 邀请同学（V133）：我的邀请码与兑换入口 -->
        <view class="feige-cell" @tap="go('/v2/pages-trade/invite/index')">
          <view class="feige-i feige-i-share-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.invite') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/help/index')">
          <view class="feige-i feige-i-bell-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.help') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/reports/index')">
          <view class="feige-i feige-i-shield-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.myReports') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="go('/v2/pages/feedback/index')">
          <view class="feige-i feige-i-comment-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.feedback') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <!-- 切换学校（F1 顶部减法）：切校是身份/账号动作，入口随四宫格撤下移入"我的"；
             目标页由服务端重签租户令牌，旧校本地缓存整体清除（见 school-switch 页） -->
        <view class="feige-cell" @tap="go('/v2/pages/school-switch/index')">
          <view class="feige-i feige-i-building-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.switchSchool') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="goSettings">
          <view class="feige-i feige-i-gear-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.settings') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="feige-cell" @tap="goSecurity">
          <view class="feige-i feige-i-shield-gray v2-profile__menu-glyph" />
          <text class="feige-cell__label">{{ t('mini.profile.accountSecurity') }}</text>
          <view class="feige-cell__arrow feige-i feige-i-chevron-grayLight" />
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
import { copyTextWithToast } from '../../shared/clipboard'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { errorTextOf, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'
import FeigeAvatar from '../shared/FeigeAvatar.vue'
import { setAdminRole } from '../shared/admin-mode'
import { accountRestriction, alertAccountRestrictionOnEnter, applyRestrictionFromProfile, formatMuteRemaining } from '../shared/account-restriction'
// R-15 第二刀：登录态只读消费 session store（不写 storage、不改变数据获取逻辑）。
import { useSessionStore } from '../../stores/session'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.tpl.profile')
const sessionStore = useSessionStore()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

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
    const profile = await me()
    user.value = profile
    applyRestrictionFromProfile(profile)
    // 管理视角由服务端角色直接驱动：管理员打开即管，普通用户/角色被回收自动关闭（2026-11-01 改造）
    setAdminRole(user.value.role)
    // 被拉黑用户进任意页面都弹窗（每会话一次，模块内去重）。
    // R-15 第二刀：只读消费 session store 的登录态——me() 成功即已登录场景下行为不变，
    // 未登录（如测试桩/异常）不弹“受限”提示（受限弹窗只对已登录用户有意义）。
    sessionStore.syncFromStorage()
    if (sessionStore.authenticated) alertAccountRestrictionOnEnter()
    await Promise.allSettled([loadVerification(), loadSections(), loadTradeStats()])
    state.value = 'success'
  } catch (cause) {
    if (!silent) {
      const info = describePageError(cause, t('mini.profile.errorLoad'))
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
