<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-user feige-page">
    <!-- 顶部壳（低代码可配区）：默认不渲染，发布 user-profile-shell 后出现公告/提示条 -->
    <LowcodeShell page-key="user-profile-shell" />
    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-user__body">
      <!-- ═══════════════════════════════════════════════════════════
           顶部壳（低代码可配区 / top shell slot）：用户信息卡
           —— 头像/handle/认证/关注粉丝计数 + 关注/私信/更多操作行；后续低代码化可整体替换
           ═══════════════════════════════════════════════════════════ -->
      <!-- Threads 式个人主页（2026-10-09 实测 threads.com/@user）：
           名字块（大 handle+认证+meta+计数）居左、大头像居右；下方等宽双钮行（关注反色+私信灰底）+ ⋯ 圆钮 -->
      <view class="v2-user__header">
        <view class="v2-user__top">
          <view class="v2-user__who">
            <view class="v2-user__name-row">
              <text class="v2-user__handle">{{ authorHandle }}</text>
              <view v-if="isVerified" class="feige-i feige-i-verified-blue v2-user__verified" />
            </view>
            <text class="v2-user__meta">{{ verificationLabel }}{{ itemTotalText }}</text>
            <!-- 关注/粉丝可点进列表页；二手来源只展示完成卖单数。 -->
            <view class="v2-user__counts">
              <text class="v2-user__count" @tap="openFollows('FOLLOWING')"><text class="v2-user__count-num">{{ followingCount }}</text> {{ t('mini.common.followingLabel') }}</text>
              <text class="v2-user__count" @tap="openFollows('FOLLOWERS')"><text class="v2-user__count-num">{{ followersCount }}</text> {{ t('mini.common.followersLabel') }}</text>
              <text v-if="secondhandSource && sellerSummary" class="v2-user__count">{{ t('mini.secondhandOrder.soldCountLine', { count: sellerSummary.soldCount }) }}</text>
              <text v-else-if="ratingSummary" class="v2-user__count v2-user__count--rating">
                {{ ratingSummary.totalCount > 0
                  ? t('mini.growth.ratingValue', { rate: Math.round(ratingSummary.rate), n: ratingSummary.totalCount })
                  : t('mini.growth.noRating') }}
              </text>
            </view>
          </view>
          <FeigeAvatar class="v2-user__big-avatar" :name="avatarInitial" :size="168" />
        </view>
        <view v-if="isDisabled" class="v2-user__disabled">
          <text>{{ t('mini.userProfile.unavailableNotice') }}</text>
        </view>
        <view v-if="!isSelf && !isDisabled" class="v2-user__btnrow">
          <button
            class="v2-user__follow-btn"
            :class="{ 'v2-user__follow-btn--on': following }"
            :disabled="followSubmitting"
            @tap="toggleFollow"
          >{{ following ? t('mini.tpl.following') : t('mini.tpl.follow') }}</button>
          <button class="v2-user__dm-btn" :disabled="dmSubmitting" @tap="startDm">{{ t('mini.common.dmLabel') }}</button>
          <view class="v2-user__more-btn feige-press" :class="{ 'v2-user__more-btn--loading': blockLoading }" :aria-label="t('mini.common.moreLabel')" @tap="openBlockSheet">
            <view class="feige-i feige-i-more-strong v2-user__more-icon" />
          </view>
        </view>
        <view v-else-if="!isDisabled" class="v2-user__self-hint"><text>{{ t('mini.userProfile.selfHint') }}</text></view>
      </view>
      <!-- ═══════════════════════════════════════════════════════════
           顶部壳 end
           ═══════════════════════════════════════════════════════════ -->

      <!-- ═══════════════════════════════════════════════════════════
           业务芯（硬编码 / business core）：在售橱窗 + 动态列表 —— 保持不动
           ═══════════════════════════════════════════════════════════ -->
      <!-- 在售橱窗（#3）：契约只回该用户本校 ON_SALE 且非匿名商品；加载失败静默降级不占位 -->
      <view v-if="showcaseItems.length > 0" class="v2-user__showcase">
        <view class="v2-user__showcase-head">
          <text class="v2-user__showcase-title">{{ t('mini.userProfile.showcaseTitle') }}</text>
          <text class="v2-user__showcase-count">{{ showcaseItems.length }} {{ t('mini.tpl.items-3') }}</text>
        </view>
        <scroll-view class="v2-user__showcase-scroll" scroll-x :show-scrollbar="false">
          <view class="v2-user__showcase-track">
            <view
              v-for="listing in showcaseItems"
              :key="listing.id"
              class="v2-user__goods"
              @tap="openListingDetail(listing.id)"
            >
              <FeigeImage v-if="showcaseCoverOf(listing)" class="v2-user__goods-cover" :src="showcaseCoverOf(listing)" mode="aspectFill" />
              <text class="v2-user__goods-title">{{ listing.title }}</text>
              <text class="v2-user__goods-price feige-price">¥{{ priceYuanOfListing(listing) }}</text>
            </view>
          </view>
        </scroll-view>
      </view>

      <!-- 统一空态：淡灰图标居中 + 加粗标题 + 淡色描述（与 feed 空态同构） -->
      <FeigeEmpty
        v-if="items.length === 0"
        icon="feige-i-comment-gray"
        :title="isSelf ? t('mini.tpl.you-have-not-posted-yet') : t('mini.tpl.no-posts-yet')"
        :copy="t('mini.userProfile.emptyFeedCopy')"
      />
      <view v-else class="v2-user__list">
        <!-- 帖子简卡收口（2026-11-15）：标题/正文/状态 pill 归 FeigePostCard；
             handle+板块·相对时间行与互动行仍归本页（#head/#foot 插槽） -->
        <FeigePostCard
          v-for="item in items"
          :key="item.id"
          class="v2-user__item"
          :item="item"
          :body-clamp="3"
          @open="openDetail(item.id)"
        >
          <template #head>
            <view class="v2-user__item-head">
              <text class="v2-user__item-author">{{ item.author?.handle ?? t('mini.tpl.campus-classmate') }}</text>
              <text class="v2-user__item-time">{{ item.boardName || t('mini.tpl.campus-square') }} · {{ relativeTimeCn(item.createdAt) }}</text>
            </view>
          </template>
          <template #foot>
            <!-- 操作行：与 feed 同一图标语言（Threads 线性图标 + 计数，0 计数隐藏） -->
            <view class="v2-user__item-stats">
              <view class="v2-user__item-act">
                <view class="feige-i feige-i-heart-gray v2-user__item-act-icon" />
                <text v-if="(item.stats?.reactionCount ?? 0) > 0" class="v2-user__item-act-count">{{ formatCount(item.stats?.reactionCount) }}</text>
              </view>
              <view class="v2-user__item-act">
                <view class="feige-i feige-i-comment-gray v2-user__item-act-icon" />
                <text v-if="(item.stats?.commentCount ?? 0) > 0" class="v2-user__item-act-count">{{ formatCount(item.stats?.commentCount) }}</text>
              </view>
              <view class="v2-user__item-act">
                <view class="feige-i feige-i-repost-gray v2-user__item-act-icon" />
                <text v-if="(item.stats?.repostCount ?? 0) > 0" class="v2-user__item-act-count">{{ formatCount(item.stats?.repostCount) }}</text>
              </view>
            </view>
          </template>
        </FeigePostCard>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else-if="items.length > 0" class="feige-more feige-more--end">{{ t('mini.common.noMore') }}</view>
      <!-- ═══════════════════════════════════════════════════════════
           业务芯 end
           ═══════════════════════════════════════════════════════════ -->
      <!-- ═══════════════════════════════════════════════════════════
           底部壳（低代码可配区 / bottom shell slot）：本页当前无固定底栏，
           关注/私信操作行已并入顶部用户信息卡；此处预留低代码底部位
           ═══════════════════════════════════════════════════════════ -->
    </view>

    <!-- 拉黑动作抽屉（V55，DM 作用域 v1）：双向 DM 禁发；内容 feed 互不可见不在本批，不做此宣称 -->
    <feige-action-sheet
      :visible="blockSheetOpen"
      :actions="blockActions"
      @select="handleBlockAction"
      @close="blockSheetOpen = false"
    />
    <!-- 举报该用户（§7.1 用户侧治理）：与内容/评论举报共用同一套原因枚举（shared/report-reasons），
         选中即提交；入口在「更多」里，而该行仅在 !isSelf 时渲染，故不存在自举报 -->
    <feige-action-sheet
      :visible="reportSheetOpen"
      :actions="reportActions"
      @select="handleReportAction"
      @close="reportSheetOpen = false"
    />
    <LowcodeShell page-key="user-profile-bottom-slot" />
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：用户主页（?userId=）。
 * 公开资料优先走 `GET /users/{id}/profile`（昵称 + 认证态 + 可用状态）；
 * 该端点不存在时（404=查无此人/已注销/跨校统一不可见/旧服务端）回落到内容项的
 * `AuthorSnapshotPublic` 快照（取 authorId 与参数一致、且非匿名的那条）。
 * 两者都没有时昵称/认证如实显示"—"，不伪造；头像不在身份域契约内，用昵称首字生成。
 * 关注状态契约里没有"查询与某人关系"的读端点：按钮初始一律"关注"，
 * 动作结果以 setFollow 返回的 FollowState.following 为准。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro, { usePullDownRefresh } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { createDmConversation, getMediaDownloadUrl, getPublicUserProfile, getUserRelationship, listBlockedUsers, listFollows, reportUser, setFollow, setUserBlocked, userContentsPager } from '../../services/api/content'
import type { Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { listUserListings, getUserRating, getSellerSummary } from '../../services/api/trade'
import type { SecondhandListing, SecondhandSellerSummary, UserRatingSummary } from '../../services/api/trade'
import { me } from '../../services/api/identity'
// R-15 第三刀：当前 viewer 只读消费 session store（有缓存则不重复拉 me()；无缓存保持原逻辑）。
import { useSessionStore } from '../../stores/session'
import { errorTextOf, formatCount, relativeTimeCn, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { applyRestrictionFromProfile } from '../shared/account-restriction'
import { contentDetailPath } from '../shared/content-status'
import { REPORT_REASONS, reportReasonLabel, type ReportReasonValue } from '../shared/report-reasons'
import { isReportInCooldown, markReportSubmitted } from '../shared/report-guard'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeSkeleton from '../shared/FeigeSkeleton.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import FeigeActionSheet from '../shared/FeigeActionSheet.vue'
import FeigeImage from '../shared/FeigeImage.vue'
import FeigeAvatar from '../shared/FeigeAvatar.vue'
import FeigePostCard from '../shared/FeigePostCard.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.userProfile')
const sessionStore = useSessionStore()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<Content[]>([])
/**
 * 公开资料（GET /users/{id}/profile）：昵称/认证/可用状态。
 * 此前只能从内容作者快照里“猜”——对方没有公开内容时整页昵称是“—”。
 * 头像/简介不在身份域契约内，故不设字段，继续用昵称首字字母头像。
 */
const publicProfile = ref<{ handle: string; verification: string; verified: boolean; disabled: boolean } | null>(null)
const loadingMore = ref(false)
const moreError = ref('')
const hasMore = ref(false)
const selfUserId = ref('')
const following = ref(false)
const followSubmitting = ref(false)
const dmSubmitting = ref(false)

// ---------- 拉黑（V55，DM 作用域 v1：双向 DM 禁发；内容 feed 互不可见不在本批，不做此宣称） ----------
const blockSheetOpen = ref(false)
const targetBlocked = ref(false)
const blockLoading = ref(false)

async function openBlockSheet(): Promise<void> {
  if (!userId.value || blockLoading.value) return
  blockLoading.value = true
  try {
    // 目标是否已被我拉黑：从我的拉黑清单一页内判定（清单极短，100 条封顶足够）
    const page = await listBlockedUsers({ limit: 100 })
    targetBlocked.value = page.items.some((entry) => entry.userId === userId.value)
    blockSheetOpen.value = true
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-check-block-status')))
  } finally {
    blockLoading.value = false
  }
}

async function handleBlockAction(key: string): Promise<void> {
  if (key === 'report') {
    // 举报走独立向导（原因枚举与内容/评论举报同源），不套用拉黑那条确认框
    // 与内容/信息流/聊天入口同口径：60s 本地冷却窗内先提示，服务端 429 由信封文案兜底（AJ2-02 / LD-07）。
    if (isReportInCooldown()) {
      feigeToast(t('mini.feed.reportCooldownHint'))
      return
    }
    reportSheetOpen.value = true
    return
  }
  const blocked = key === 'block'
  // Threads 对齐：拉黑有确认框（带后果说明）；解除拉黑立即执行
  if (blocked) {
    const confirmed = await Taro.showModal({
      title: t('mini.tpl.block-user-title', { p1: authorHandle.value }),
      get content() { return t('mini.enums.data.both-sides-cannot-dm-after-blocking-return-here-') },
    })
    if (!confirmed?.confirm) return
  }
  try {
    await setUserBlocked({ targetUserId: userId.value, blocked })
    targetBlocked.value = blocked
    feigeToast(blocked ? t('mini.tpl.blocked-you-can-no-longer-message-each-other') : t('mini.tpl.unblocked'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, blocked ? t('mini.tpl.failed-to-block') : t('mini.tpl.failed-to-unblock')))
  }
}

/** 「更多」菜单：举报与拉黑/解除同处一板；拉黑带后果说明确认，解除即时生效。 */
const blockActions = computed(() => [
  { key: 'report', label: t('mini.tpl.report-this-user'), danger: true },
  ...(targetBlocked.value
    ? [{ key: 'unblock', get label() { return t('mini.enums.data.remove-blacklist') }, danger: false }]
    : [{ key: 'block', get label() { return t('mini.enums.data.blacklist') }, danger: true }]),
])

// ---------- 举报该用户（§7.1 用户侧治理） ----------
const reportSheetOpen = ref(false)
const reportSubmitting = ref(false)
/** 原因表直接用 shared/report-reasons（与内容/评论举报同源），文案不另起一套。 */
const reportActions = REPORT_REASONS.map((item) => ({ key: item.value, label: reportReasonLabel(item.value) }))

/**
 * 举报提交（理由抽屉选中即提交，与 chat 页同口径：举报是低风险治理动作，不再加一道确认框）。
 * 域外原因值直接丢弃，不把一个服务端枚举里没有的值打到端点上。
 */
async function handleReportAction(reasonKey: string): Promise<void> {
  const picked = REPORT_REASONS.find((item) => item.value === reasonKey)
  if (!picked || !userId.value || reportSubmitting.value) return
  reportSubmitting.value = true
  try {
    const receipt = await reportUser(userId.value, { reason: picked.value as ReportReasonValue })
    markReportSubmitted()
    feigeToast(receipt.status === 'RECEIVED' ? t('mini.tpl.report-accepted') : t('mini.common.reportSubmitted'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.reportFailed')))
  } finally {
    reportSubmitting.value = false
  }
}

let pager: CursorPager<Content> | null = null
let loadGeneration = 0

const userId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.userId ?? ''
})
const secondhandSource = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.source === 'SECONDHAND'
})

const isSelf = computed(() => Boolean(selfUserId.value) && selfUserId.value === userId.value)

/** 只信任 authorId 与参数一致、且非匿名的作者快照（匿名内容带的是稳定别名）。 */
const authorSnapshot = computed(() => {
  for (const item of items.value) {
    const author = item.author
    if (author && !author.anonymous && author.authorId === userId.value) return author
  }
  return null
})

const authorHandle = computed(() => publicProfile.value?.handle ?? authorSnapshot.value?.handle ?? '—')
const isVerified = computed(() => publicProfile.value?.verified ?? authorSnapshot.value?.verification === 'VERIFIED')
/** 账号被停用/封禁：不再给一个点下去只会失败的关注/私信按钮。 */
const isDisabled = computed(() => publicProfile.value?.disabled === true)
const avatarInitial = computed(() => {
  const handle = publicProfile.value?.handle ?? authorSnapshot.value?.handle
  return handle ? handle.slice(0, 1).toUpperCase() : '？'
})

const verificationLabel = computed(() => {
  const verification = publicProfile.value?.verification ?? authorSnapshot.value?.verification
  if (!verification) return '—'
  if (verification === 'VERIFIED') return t('mini.tpl.verified')
  if (verification === 'PENDING') return t('mini.tpl.verification-under-review')
  return t('mini.tpl.unverified')
})

/** 帖子小计（Threads 主页的 "N 帖子" 行）。
 *  契约 ContentListResponse 无 total 字段：首屏 items.length 是已加载数不是总数，
 *  不能拿它冒充总数。有动态时只显示静态标签"Ta的动态"，不编造数字。 */
const itemTotalText = computed(() => (items.value.length > 0 ? t('mini.tpl.their-posts') : ''))

// 关注/粉丝计数（论坛 P3-8）。
// 粉丝数：走 GET /users/{id}/relationship 的 followersCount —— 契约里**已经存在**的字段
//   （required，后端 FollowApplicationService 走真实 COUNT），零契约改动。
// 关注数：走 GET /follows 的 total（本轮为 P3-8 补进契约 FollowListResponse 的必填字段，
//   后端按生效事实 COUNT）。此前契约没有 total，只能按一页 items 长度近似，超过一页恒 "99+"。
// 两个口径都是"关系的真实总数"，不等于能翻到的条目数：隐私不可见的人不进 items 但仍在总数内。
const followingCount = ref('0')
const followersCount = ref('0')
// 好评率外显（GET /users/{id}/rating，契约已登记 UserRatingSummary）。
// 失败/无评价都不渲染数字行：loading 期为 null，有响应但 totalCount=0 显示"暂无评价"。
const ratingSummary = ref<UserRatingSummary | null>(null)
const sellerSummary = ref<SecondhandSellerSummary | null>(null)

/** 精确计数展示：0 显示 "0"（不能像 formatCount 那样返回空串，否则" 粉丝"前面没有数字）。 */
function exactCount(value: unknown): string {
  if (typeof value !== 'number' || !Number.isFinite(value) || value < 0) return '0'
  return value < 10_000 ? String(value) : formatCount(value)
}

async function loadCounts(): Promise<void> {
  if (!userId.value) return
  const [relationship, followingPage] = await Promise.allSettled([
    getUserRelationship(userId.value),
    // limit 取 1：只为拿 total 计数，不需要真的拉一页条目（契约 total 与分页无关）
    listFollows({ userId: userId.value, relation: 'FOLLOWING', limit: 1 }),
  ])
  // 关注态同样只认服务端关系聚合：它决定按钮文案与点击后的动作方向，
  // 漏读会让已关注用户永远看到"关注"（点一次是重复关注，取消要按两次）。
  if (relationship.status === 'fulfilled') {
    following.value = relationship.value?.following === true
  }
  // 形状守卫：读取失败保持 0（不因畸形响应把页面拖进未处理拒绝）
  followersCount.value = relationship.status === 'fulfilled'
    ? exactCount(relationship.value?.followersCount)
    : '0'
  followingCount.value = followingPage.status === 'fulfilled'
    ? exactCount(followingPage.value?.total)
    : '0'
  if (secondhandSource.value) {
    ratingSummary.value = null
    try {
      sellerSummary.value = await getSellerSummary(userId.value)
    } catch {
      sellerSummary.value = null
    }
  } else {
    sellerSummary.value = null
    try {
      ratingSummary.value = await getUserRating(userId.value)
    } catch {
      ratingSummary.value = null
    }
  }
}

function openFollows(relation: 'FOLLOWING' | 'FOLLOWERS'): void {
  if (!userId.value) return
  void Taro.navigateTo?.({ url: `/v2/pages-trade/follows/index?userId=${userId.value}&relation=${relation}` })
}

// ---------- 在售橱窗（#3）：与帖子流互不阻塞，失败降级为不展示 ----------

const showcaseItems = ref<SecondhandListing[]>([])
/** 封面直链缓存（mediaId → 短时效 URL），与内容图同一取链机制。 */
const showcaseMedia = reactive<Record<string, string>>({})

async function loadShowcase(): Promise<void> {
  if (!userId.value) return
  try {
    const page = await listUserListings(userId.value, { limit: 10 })
    showcaseItems.value = page.items
    for (const listing of page.items) {
      const coverId = listing.mediaIds?.[0]
      if (coverId && !showcaseMedia[coverId]) {
        try {
          showcaseMedia[coverId] = (await getMediaDownloadUrl(coverId)).url
        } catch {
          // 取链失败按"无图"占位，卡片仍有标题与价格
        }
      }
    }
  } catch {
    showcaseItems.value = []
  }
}

function showcaseCoverOf(listing: SecondhandListing): string {
  const coverId = listing.mediaIds?.[0]
  return coverId ? (showcaseMedia[coverId] ?? '') : ''
}

/** minor（分）→ 简洁价签：整数元省略小数。 */
function priceYuanOfListing(listing: SecondhandListing): string {
  const minor = listing.priceAmountMinor
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

function openListingDetail(listingId: string): void {
  if (listingId) void Taro.navigateTo?.({ url: `/v2/pages-trade/secondhand-order/index?listingId=${listingId}` })
}

async function loadSelf(): Promise<void> {
  // R-15 第三刀：优先只读 session store 的 viewer（登录成功/刷新后由 auth/client 写入）；
  // 无缓存时保持原行为（me()），不改变数据获取逻辑。
  sessionStore.syncFromStorage()
  const cachedViewerId = sessionStore.viewer?.id
  if (cachedViewerId) {
    selfUserId.value = cachedViewerId
    return
  }
  try {
    const user = await me()
    selfUserId.value = user.userId
    applyRestrictionFromProfile(user)
  } catch {
    selfUserId.value = ''
  }
}

async function loadPublicProfile(): Promise<void> {
  if (!userId.value) return
  try {
    publicProfile.value = await getPublicUserProfile(userId.value)
  } catch {
    // 404=查无此人/已注销/跨校统一不可见；静默回落到内容作者快照，不把整页打进 error
    publicProfile.value = null
  }
}

async function load(): Promise<void> {
  if (!userId.value) {
    state.value = 'empty'
    errorText.value = ''
    return
  }
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  void loadPublicProfile()
  try {
    pager = userContentsPager(userId.value, { limit: 10 })
    const page = await pager.next()
    if (generation !== loadGeneration) return
    items.value = page?.items ?? []
    hasMore.value = Boolean(page?.hasMore)
    state.value = items.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    const info = describePageError(cause, t('mini.tpl.failed-to-load-user-content'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || !hasMore.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration || !page) return
    items.value = [...items.value, ...page.items]
    hasMore.value = page.hasMore
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

function openDetail(contentId: string): void {
  if (contentId) Taro.navigateTo({ url: contentDetailPath(contentId) })
}

async function toggleFollow(): Promise<void> {
  if (!userId.value || followSubmitting.value) return
  followSubmitting.value = true
  try {
    const result = await setFollow({ targetUserId: userId.value, follow: !following.value })
    following.value = result.following
    feigeToast(result.following ? t('mini.common.followed') : t('mini.common.unfollowed'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.followFailed')))
  } finally {
    followSubmitting.value = false
  }
}

async function startDm(): Promise<void> {
  if (!userId.value || dmSubmitting.value) return
  dmSubmitting.value = true
  try {
    const conversation = await createDmConversation({ peerUserId: userId.value, source: 'PROFILE' })
    await Taro.navigateTo({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.dmCreateFailed')))
  } finally {
    dmSubmitting.value = false
  }
}

defineExpose({
  state,
  errorText,
  userId,
  items,
  hasMore,
  loadingMore,
  moreError,
  selfUserId,
  isSelf,
  authorHandle,
  verificationLabel,
  following,
  followingCount,
  followersCount,
  ratingSummary,
  loadCounts,
  showcaseItems,
  loadShowcase,
  showcaseCoverOf,
  priceYuanOfListing,
  openListingDetail,
  load,
  loadMore,
  openDetail,
  toggleFollow,
  startDm,
  reportSheetOpen,
  reportActions,
  reportSubmitting,
  handleReportAction,
})

// 下拉刷新：主页三块数据（内容流 / 关注粉丝计数 / 在售橱窗）一起重拉（论坛 P3-8）。
usePullDownRefresh(() => {
  void Promise.all([load(), loadCounts(), loadShowcase()]).finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

onMounted(() => {
  void load()
  void loadSelf()
  void loadCounts()
  void loadShowcase()
})
</script>

<style lang="scss">
.v2-user {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 0;
  box-sizing: border-box;

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body { display: flex; flex-direction: column; padding-bottom: calc(32rpx + env(safe-area-inset-bottom)); }
  /* Threads 式主页头（threads.com 实测）：名字块居左、大头像居右、等宽双钮行 */
  &__header { padding: 24rpx 28rpx; display: flex; flex-direction: column; gap: 20rpx; }
  &__top { display: flex; align-items: flex-start; justify-content: space-between; gap: 24rpx; }
  &__avatar-row { display: flex; align-items: flex-start; justify-content: space-between; }
  &__big-avatar {
    width: 168rpx; height: 168rpx;
    /* 大头像首字母沿用页面 60rpx 口径，覆盖 FeigeAvatar 默认字号 */
    .feige-avatar__initial { font-size: calc(60rpx * var(--feige-font-scale, 1)); }
  }
  &__actions { display: flex; gap: 14rpx; padding-top: 12rpx; }
  &__self-hint {
    align-self: flex-start;
    padding: 10rpx 24rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted);
    text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-weight: 600; }
  }
  &__who { display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__name-row { display: flex; align-items: center; gap: 10rpx; }
  &__handle { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); letter-spacing: -0.5rpx; }
  &__verified { width: 32rpx; height: 32rpx; }
  &__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__counts { display: flex; gap: 32rpx; padding-top: 6rpx; align-items: baseline; }
  &__count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__count-num { font-weight: 800; color: var(--feige-text); }
  &__count--rating { color: var(--feige-success-text); font-weight: 600; }
  /* 等宽双钮行（Threads 口径：关注 CTA 蓝 + 私信灰底 + ⋯ 圆钮） */
  /* 账号停用/封禁：灰底灰字在深色皮肤上会变成一块脏灰，改用面底 + 细边框 */
  &__disabled {
    padding: 16rpx 22rpx;
    border-radius: var(--feige-radius-md);
    border: 1PX solid var(--feige-border);
    background: var(--feige-surface);
    text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
  }
  &__btnrow { display: flex; align-items: center; gap: 16rpx; }
  /* 主按钮（关注）：CTA 蓝底白字胶囊；次按钮（私信/已关注）：灰底灰字；统一 :active 缩放 */
  &__follow-btn {
    flex: 1; margin: 0; padding: 0; height: 76rpx; line-height: 76rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__follow-btn--on { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  &__dm-btn {
    flex: 1; margin: 0; padding: 0; height: 76rpx; line-height: 76rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__more-btn {
    /* 76rpx≈39.6px 略低于 44pt 最小可点尺寸，撑到 88rpx（≈45.8px）；
       页面顶部右侧这是个孤立的图标键，点空就等于"更多"打不开。 */
    width: 88rpx; height: 88rpx; flex-shrink: 0;
    border-radius: 50%;
    background: var(--feige-surface-muted);
    display: flex; align-items: center; justify-content: center;
    &--loading { opacity: 0.45; }
  }
  &__more-icon { width: 34rpx; height: 34rpx; }
  /* 在售橱窗（#3）：横向滚动商品条 */
  &__showcase { padding: 0 0 8rpx; }
  &__showcase-head { display: flex; align-items: baseline; gap: 12rpx; padding: 0 28rpx 14rpx; }
  &__showcase-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__showcase-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__showcase-scroll {
    display: block;
    width: 100%;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
    white-space: nowrap;
  }
  &__showcase-track { display: inline-flex; gap: 14rpx; padding: 4rpx 28rpx 12rpx; }
  &__goods {
    display: inline-flex; flex-direction: column; gap: 8rpx;
    width: 200rpx; padding: 12rpx;
    background: var(--feige-surface); border: 1PX solid var(--feige-border); border-radius: var(--feige-radius-lg);
    &:active { transform: scale(0.97); }
  }
  &__goods-cover {
    width: 100%; height: 176rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); display: block;
  }
  &__goods-title {
    width: 100%;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); line-height: 1.4;
    word-break: break-word;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
    white-space: normal; box-sizing: border-box;
  }
  &__goods-price { font-size: calc(26rpx * var(--feige-font-scale, 1)); }
  /* 帖子流：Threads 式分隔线列表。条目容器形制与标题/正文/状态徽标已归
     pages/shared/FeigePostCard.vue；通栏内边距是本页列表的上下文版式，
     经外壳类 v2-user__item（class fallthrough 落在组件根上）以后代选择器覆盖
     组件 flat 形制的默认 padding（两条类名的特异性压过组件单类，与样式注入顺序无关）。 */
  &__list { display: flex; flex-direction: column; border-top: var(--feige-divider-width) solid var(--feige-divider-color); }
  &__list .v2-user__item { padding: 24rpx 28rpx; gap: 10rpx; }
  &__item-head { display: flex; align-items: center; gap: 12rpx; }
  &__item-author { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__item-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 操作行：与 feed 同一图标语言（Threads 线性图标 + 计数） */
  &__item-stats { display: flex; align-items: center; gap: 44rpx; }
  &__item-act { display: inline-flex; align-items: center; gap: 10rpx; }
  &__item-act-icon { width: 32rpx; height: 32rpx; }
  &__item-act-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  /* 统一空态：淡灰图标 + 加粗标题 + 淡色描述，全部居中 */
  &__empty {
    display: flex; flex-direction: column; align-items: center; text-align: center;
    padding: 96rpx 48rpx; gap: 14rpx;
  }
  &__empty-icon { width: 72rpx; height: 72rpx; opacity: 0.45; }
}
/* H5 下 Taro 的 button 不是原生 button，text-align 缺省 start：
   关注 / 私信两个胶囊的标签会顶到左边缘、被圆角切掉（390 实测「关注」压到 x=0） */
.v2-user__follow-btn, .v2-user__dm-btn { text-align: center; }
</style>
