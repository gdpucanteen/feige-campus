<template>
  <view class="v2-notify">
    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-notify__body">
      <!-- 未读数是"本次已加载范围"的本地统计（契约事实见脚本注释），如实标注口径 -->
      <view class="v2-notify__toolbar">
        <text class="v2-notify__unread">{{ t('mini.notificationsPanel.unreadCount', { count: unreadCount }) }}{{ serverUnreadCount === null ? t('mini.notificationsPanel.loadedScope') : '' }}</text>
        <view class="v2-notify__toolbar-actions">
          <view
            v-if="unreadCount > 0"
            class="v2-notify__toggle feige-press"
            :class="{ 'v2-notify__toggle--busy': markingAll }"
            @tap="markAll"
          >
            <text>{{ markingAll ? t('mini.notificationsPanel.processing') : t('mini.notificationsPanel.markAllRead') }}</text>
          </view>
          <view
            class="v2-notify__toggle feige-press"
            :class="{ 'v2-notify__toggle--on': unreadOnly }"
            @tap="toggleUnreadOnly"
          >
            <text>{{ unreadOnly ? t('mini.tpl.unread-only-on') : t('mini.tpl.unread-only-off') }}</text>
          </view>
        </view>
      </view>

      <!-- 管理待办：后台授权后自动出现，无权限的人看不到；点进即处置页 -->
      <view v-if="adminWorkVisible" class="v2-notify__work feige-press" @tap="openAdminWork">
        <view class="feige-i feige-i-shield-gray v2-notify__work-icon" />
        <view class="v2-notify__work-copy">
          <text class="v2-notify__work-title">{{ t('mini.common.pending-work') }}</text>
          <text class="v2-notify__work-hint">{{ t('mini.common.pending-work-hint') }}</text>
        </view>
        <view class="feige-i feige-i-chevron-grayLight v2-notify__work-arrow" />
      </view>

      <!-- 类目入口：后台 notifications.layoutMode 控制版式。默认 4×2 图标宫格，
           其余类目收进「更多」，不再把 12 枚胶囊横着挤成一条。 -->
      <scroll-view v-if="notifyLayoutMode === 'chips'" class="v2-notify__chips" scroll-x :show-scrollbar="false">
        <view class="v2-notify__chip-row">
          <view
            v-for="chip in categoryChips"
            :key="chip.value"
            class="v2-notify__chip feige-press"
            :class="{ 'v2-notify__chip--on': activeCategory === chip.value }"
            @tap="switchCategory(chip.value)"
          >
            <text>{{ chip.label }}</text>
            <text
              v-if="chip.value && categoryUnread[chip.value] > 0"
              class="v2-notify__chip-badge"
            >{{ categoryUnread[chip.value] > 99 ? '99+' : categoryUnread[chip.value] }}</text>
          </view>
        </view>
      </scroll-view>
      <view
        v-else
        class="v2-notify__palette"
        :class="`v2-notify__palette--${notifyLayoutMode}`"
      >
        <view
          v-for="chip in featuredChips"
          :key="chip.value"
          class="v2-notify__tile feige-press"
          :class="{ 'v2-notify__tile--on': activeCategory === chip.value }"
          @tap="switchCategory(chip.value)"
        >
          <view class="v2-notify__tile-icon-wrap">
            <view class="feige-i v2-notify__tile-icon" :class="chip.icon" />
            <text
              v-if="chip.value && categoryUnread[chip.value] > 0"
              class="v2-notify__chip-badge v2-notify__tile-badge"
            >{{ categoryUnread[chip.value] > 99 ? '99+' : categoryUnread[chip.value] }}</text>
          </view>
          <text class="v2-notify__tile-label">{{ chip.label }}</text>
        </view>
        <view v-if="hiddenChips.length > 0" class="v2-notify__tile v2-notify__tile--more feige-press" @tap="moreOpen = true">
          <view class="v2-notify__tile-icon-wrap">
            <view class="feige-i feige-i-more-gray v2-notify__tile-icon" />
          </view>
          <text class="v2-notify__tile-label">{{ t('mini.common.moreLabel') }}</text>
        </view>
      </view>

      <FeigeBottomSheet :visible="moreOpen" :title="t('mini.common.moreLabel')" raised @close="moreOpen = false">
        <view class="v2-notify__more-grid">
          <view
            v-for="chip in hiddenChips"
            :key="chip.value"
            class="v2-notify__more-tile feige-press"
            :class="{ 'v2-notify__more-tile--on': activeCategory === chip.value }"
            @tap="pickMoreCategory(chip.value)"
          >
            <view class="feige-i v2-notify__more-icon" :class="chip.icon" />
            <text class="v2-notify__more-label">{{ chip.label }}</text>
            <text
              v-if="chip.value && categoryUnread[chip.value] > 0"
              class="v2-notify__chip-badge v2-notify__tile-badge"
            >{{ categoryUnread[chip.value] > 99 ? '99+' : categoryUnread[chip.value] }}</text>
          </view>
        </view>
      </FeigeBottomSheet>


      <text v-if="platformLoadError" class="v2-notify__platform-error feige-press" @tap="load">
        {{ platformLoadError }} {{ t('mini.tpl.tap-to-retry') }}
      </text>

      <FeigeEmpty
        v-if="state === 'empty'"
        icon="feige-i-bell-indigo"
        :title="unreadOnly ? t('mini.tpl.no-unread-notifications-switch-back-to-see-all') : t('mini.tpl.no-notifications-yet')"
        :copy="t('mini.notificationsPanel.emptyCopy')"
      />

      <!-- Threads 活动页是"平面时间倒序列表"（无分组标题、无行分隔线）：
           行 = 头像堆叠 + 标题 + 行内灰色相对时间 + 内容摘要 + 行尾（关注按钮 | 缩略图 | 未读蓝点） -->
      <view v-else class="v2-notify__list">
        <view
          v-for="item in sortedItems"
          :key="item.id"
          class="v2-notify__item feige-press"
          :class="{ 'v2-notify__item--unread': !item.read }"
          @tap="openNotification(item)"
        >
          <view class="v2-notify__item-row">
            <view v-if="actorsOf(item).length > 0" class="v2-notify__stack">
              <view
                v-for="actor in actorsOf(item).slice(0, STACK_AVATARS)"
                :key="actor.actorId"
                class="feige-avatar feige-avatar--sm v2-notify__stack-avatar"
                :style="{ background: avatarColorOf(actor.actorId) }"
              >{{ initialOf(actor.handle) }}</view>
              <view v-if="extraActorCount(item) > 0" class="v2-notify__stack-more">+{{ extraActorCount(item) }}</view>
            </view>
            <view v-else class="feige-avatar feige-avatar--md v2-notify__avatar">
              <view class="feige-i feige-i-bell-indigo v2-notify__bell" />
            </view>
            <view class="v2-notify__item-main">
              <view class="v2-notify__title-row">
                <text class="v2-notify__title">{{ item.title }}</text>
                <text class="v2-notify__time">{{ relativeTimeOf(item.createdAt) }}</text>
              </view>
              <text v-if="item.snippet" class="v2-notify__snippet">{{ item.snippet }}</text>
              <!-- 举报结果通知的裁决理由（PMX-P1-12）：服务端按读者回读举报行下发，
                   与 snippet 互斥（举报通知不带承载内容），所以复用同一条灰色摘要行 -->
              <text v-else-if="item.decisionReason" class="v2-notify__snippet">{{ item.decisionReason }}</text>
            </view>
            <!-- 关注类通知（Threads 口径）：行内关注/已关注按钮，态来自 actors[].following -->
            <view
              v-if="followTargetOf(item)"
              class="v2-notify__follow feige-press"
              :class="{
                'v2-notify__follow--on': followTargetOf(item)!.following,
                'v2-notify__follow--busy': followPendingId === followTargetOf(item)!.actorId,
              }"
              @tap.stop="toggleFollow(item)"
            >
              <text>{{ followTargetOf(item)!.following ? t('mini.tpl.following') : t('mini.tpl.follow') }}</text>
            </view>
            <FeigeImage
              v-else-if="thumbUrlOf(item)"
              class="v2-notify__thumb"
              :src="thumbUrlOf(item)"
              mode="aspectFill"
            />
            <view v-if="!item.read" class="v2-notify__dot v2-notify__dot--on" />
          </view>
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="anyHasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else-if="state === 'success'" class="feige-more feige-more--end">{{ t('mini.notificationsPanel.noMore') }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 通知列表面板（Threads /activity 同构，2026-10-08 实测口径）。
 * 同时服务两处宿主：独立页 /v2/pages-trade/notifications 与 消息 tab（dm-list）的「通知」页签，
 * 因此页面级能力（useReachBottom / usePullDownRefresh / page-meta）全部留在宿主页面，
 * 本组件只暴露 load/loadMore 等方法供宿主转发。
 * 契约事实：
 *  - 列表参数 cursor/limit/unreadOnly/category；"只看未读"走服务端 unreadOnly 参数（真实接口参数）。
 *  - NotificationListResponse 契约有 unreadCount；服务端给了就用服务端口径（全量未读），
 *    没给（异常/旧响应）才退回"已加载条目本地统计"并在 UI 标注口径，两种口径都不伪装。
 *  - 已读是显式写操作：点未读条目 → PUT /notifications/{id}/read，成功后才本地置已读；
 *    标记失败 toast 服务端文案，条目保持未读（事实不提前翻转）。
 *  - 点击同时跳转目标（论坛 P1-20）：评论/回复按 contentId 进详情，赞按 targetId/targetType 分流，
 *    私信进会话，关注进对方主页；其余类目契约没有落地页，不跳不猜。
 *  - 原"私信入口行"已移除：dm-list 本就是 tabBar 页，notifyTo 打不开 tab 页（weapp 限制），
 *    且 Threads /activity 也没有私信入口。
 */
import { invalidateBadge } from '../../shared/tabbar-badge'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { mapWithConcurrency } from '../../shared/concurrency'
import {
  getMediaDownloadUrl,
  getNotificationUnreadCounts,
  listNotifications,
  listPlatformNotifications,
  markAllNotificationsRead,
  markAllPlatformNotificationsRead,
  markNotificationRead,
  markNotificationBatchRead,
  markPlatformNotificationRead,
  setFollow,
  type Notification,
} from '../../services/api/content'
import { errorTextOf, relativeTimeCn as relativeTimeOf, describePageError, type PageErrorKind, type PagePhase } from './page-utils'
import FeigeErrorPhase from './FeigeErrorPhase.vue'
import FeigeEmpty from './FeigeEmpty.vue'
import FeigeSkeleton from './FeigeSkeleton.vue'
import FeigeImage from './FeigeImage.vue'
import FeigeBottomSheet from './FeigeBottomSheet.vue'
import { contentDetailPath } from './content-status'
import { loadNotifyLayout, notifyLayout as currentNotifyLayout, type NotifyLayout } from './notify-layout'
import { onRealtimeNotification, startRealtimeNotifications } from '../../services/realtime-notify'
import { useMiniI18n } from '../../i18n'
import { can, refreshAbilities } from './abilities'

const props = defineProps<{ layout?: NotifyLayout }>()
const { t } = useMiniI18n()

// 枚举来源：schema NotificationCategory（COMMENT/REPLY/REACTION/FOLLOW/DM/SYSTEM/TRADE/VERIFICATION/REMINDER/PARTY）
const CATEGORY_LABELS: Record<Notification['category'], string> = {
  get COMMENT() { return t('mini.enums.data.comment') },
  REPLY: t('mini.common.replyAction'),
  get REACTION() { return t('mini.enums.data.reactions') },
  FOLLOW: t('mini.common.followingLabel'),
  DM: t('mini.common.dmLabel'),
  get SYSTEM() { return t('mini.enums.data.system-notices') },
  get TRADE() { return t('mini.enums.data.trade') },
  get VERIFICATION() { return t('mini.enums.data.verification') },
  get REMINDER() { return t('mini.enums.data.reminder') },
  // 组局动作（P0-8）：有人报名/退出了你的组局，收件人=组织者
  get PARTY() { return t('mini.tpl.party') },
}

const PAGE_SIZE = 20

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<Notification[]>([])
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')
const unreadOnly = ref(false)
const markingIds = new Set<string>()
const markingAll = ref(false)
// 行内关注/取关在途闸：同一操作者响应返回前连点只发一次 setFollow，避免双击连发翻转
const followPendingId = ref('')
const serverUnreadCount = ref<number | null>(null)
// P2-10：按类目未读数（服务端合并社交 + 平台两源）。拉取失败时保持空对象，
// 胶囊不显示角标；不拿列表当前页的局部统计冒充类目总数。
const categoryUnread = ref<Record<string, number>>({})

/**
 * 收件箱有两个事实源：
 *  - 社交通知：GET /notifications，按动作做策略脱敏/渲染；
 *  - 平台通知：GET /notifications/platform，交易/跑腿/审核/运营，标题/正文/route 已落库。
 * 它们只在展示层合并；已读写回各自端点，绝不把平台 id 打到社交通知接口上。
 */
const platformItems = ref<Notification[]>([])
const platformNextCursor = ref<string | null>(null)
const platformHasMore = ref(false)
const platformLoadError = ref('')
const platformIds = computed(() => new Set(platformItems.value.map((item) => item.id)))

const PLATFORM_CATEGORIES = new Set(['TRADE', 'SYSTEM', 'VERIFICATION', 'REMINDER'])

/** 当前类目需要请求社交通知源吗？TRADE/VERIFICATION/REMINDER 只有平台事实。 */
function socialCategory(): string | null {
  if (activeCategory.value === '') return ''
  return activeCategory.value === 'TRADE' || activeCategory.value === 'VERIFICATION'
    || activeCategory.value === 'REMINDER' ? null : activeCategory.value
}

/** 当前类目需要请求平台通知源吗？社交专属类目不需要。 */
function platformCategory(): string | null {
  if (activeCategory.value === '') return ''
  return PLATFORM_CATEGORIES.has(activeCategory.value) ? activeCategory.value : null
}

// M7：列表代际守卫。switchCategory / toggleUnreadOnly 触发 load() 时自增，
// 使在途的 loadMore() 旧响应不得再 append 进新类目的列表（否则旧类目尾页会污染新类目）。
let listGeneration = 0

// ---------- 类目筛选 chips（对标 /activity 顶部横滚胶囊） ----------
const activeCategory = ref('')

/**
 * 类目图标：后台版式切换后每个入口都要有可识别的图形，不能只靠文字。
 * 全部/私信共用消息图标；组局用课程帽，避免再画一套语义不确定的图形。
 */
const CATEGORY_ICONS: Record<string, string> = {
  '': 'feige-i-message-gray',
  COMMENT: 'feige-i-comment-gray',
  REPLY: 'feige-i-repost-gray',
  REACTION: 'feige-i-heart-gray',
  FOLLOW: 'feige-i-user-gray',
  DM: 'feige-i-message-gray',
  SYSTEM: 'feige-i-bell-gray',
  TRADE: 'feige-i-box-gray',
  VERIFICATION: 'feige-i-shield-gray',
  REMINDER: 'feige-i-clock-gray',
  PARTY: 'feige-i-cap-indigo',
}

const categoryChips = computed(() => ([
  { value: '', label: t('mini.common.all'), icon: CATEGORY_ICONS[''] },
  ...Object.entries(CATEGORY_LABELS).map(([value, label]) => ({
    value,
    label,
    icon: CATEGORY_ICONS[value] ?? 'feige-i-bell-gray',
  })),
]))

const remoteLayout = ref<NotifyLayout>(currentNotifyLayout())
/** prop 优先（独立页 query 预览用）；否则跟随后台 notifications.layoutMode。 */
const notifyLayoutMode = computed<NotifyLayout>(() => props.layout ?? remoteLayout.value)

/**
 * 宫格只露高频类目，其余进「更多」：12 枚入口全部铺开会占掉半屏，
 * 默认 4×2（7 个真实类目 + 更多），5 列 Dock 放 9 个真实类目 + 更多。
 * 顺序按使用频次显式排：交易必须留在首屏，私信/认证/提醒/组局收进更多。
 */
const FEATURED_ORDER = ['', 'COMMENT', 'REPLY', 'REACTION', 'FOLLOW', 'SYSTEM', 'TRADE',
  'DM', 'VERIFICATION', 'REMINDER', 'PARTY']
const orderedChips = computed(() => {
  const all = categoryChips.value
  const known = FEATURED_ORDER
    .map((value) => all.find((chip) => chip.value === value))
    .filter((chip): chip is NonNullable<typeof chip> => Boolean(chip))
  return [...known, ...all.filter((chip) => !FEATURED_ORDER.includes(chip.value))]
})
const featuredCount = computed(() => (notifyLayoutMode.value === 'dock' ? 9 : 7))
const featuredChips = computed(() => orderedChips.value.slice(0, featuredCount.value))
const hiddenChips = computed(() => orderedChips.value.slice(featuredCount.value))
const moreOpen = ref(false)

function pickMoreCategory(value: string): void {
  moreOpen.value = false
  void switchCategory(value)
}

function switchCategory(value: string): Promise<void> {
  if (activeCategory.value === value) return Promise.resolve()
  activeCategory.value = value
  return load()
}

const unreadCount = computed(() => {
  // 类目筛选下头部必须报该类目的未读数：服务端 total 是全局口径，
  // 切到"交易"时列表可能一条未读都没有，头部却还写"未读 5 条"（2.32）。
  if (activeCategory.value) {
    const scoped = categoryUnread.value[activeCategory.value]
    if (typeof scoped === 'number') return scoped
  }
  if (serverUnreadCount.value !== null) return serverUnreadCount.value
  return sortedItems.value.reduce((sum, item) => (item.read ? sum : sum + 1), 0)
})

/** 分页按钮同时看两个来源，平台通知还有下一页时不能被社交流的 hasMore 挡住。 */
const anyHasMore = computed(() => hasMore.value || platformHasMore.value)

function categoryLabel(category: Notification['category']): string {
  return CATEGORY_LABELS[category] ?? category
}

/** 两个来源在展示层合并，按 createdAt 倒序；服务端各自已倒序，这里只做归并。 */
const sortedItems = computed(() => [...items.value, ...platformItems.value]
  .sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt)))

/** 头像堆叠：actors 取服务端补的展示别名（最多 3 个入叠）；无操作者的系统通知显示铃铛。 */
const STACK_AVATARS = 3

function actorsOf(item: Notification): Array<{ actorId: string; handle: string }> {
  return (item.actors ?? []).filter((actor) => typeof actor.handle === 'string' && actor.handle.trim() !== '')
}

function extraActorCount(item: Notification): number {
  const total = item.actorIds?.length ?? 0
  return Math.max(0, total - STACK_AVATARS)
}

/** 昵称首字（截 code point，避免组合 emoji 拆半）。 */
function initialOf(handle: string): string {
  const trimmed = handle.trim()
  return [...trimmed][0]?.toUpperCase() ?? '?'
}

/** actorId 稳定哈希 → 固定色板：同一操作者永远同色（Threads 多头像同构）。 */
const AVATAR_COLORS = ['#7c6cf2', '#e0708f', '#3ba776', '#d9944f', '#4f9dd9', '#9a6cd9', '#d96f5c', '#5cabbd']
function avatarColorOf(actorId: string): string {
  let hash = 0
  for (let i = 0; i < actorId.length; i += 1) {
    hash = (hash * 31 + actorId.charCodeAt(i)) >>> 0
  }
  return AVATAR_COLORS[hash % AVATAR_COLORS.length]
}

function listQuery(): { limit: number; unreadOnly?: boolean; category?: string } {
  const query: { limit: number; unreadOnly?: boolean; category?: string } = { limit: PAGE_SIZE }
  if (unreadOnly.value) query.unreadOnly = true
  const category = socialCategory()
  // 类目筛选 chips：'' = 全部，不传参数；TRADE 等平台类目不进社交流
  if (category) query.category = category
  return query
}

function platformQuery(cursor?: string): { limit: number; unreadOnly?: boolean; category?: string; cursor?: string } {
  const query: { limit: number; unreadOnly?: boolean; category?: string; cursor?: string } = { limit: PAGE_SIZE }
  if (unreadOnly.value) query.unreadOnly = true
  const category = platformCategory()
  if (category) query.category = category
  if (cursor) query.cursor = cursor
  return query
}

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  const generation = ++listGeneration
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  platformLoadError.value = ''
  const social = socialCategory()
  const platform = platformCategory()
  try {
    const [socialResult, platformResult, countsResult] = await Promise.allSettled([
      social === null ? Promise.resolve(null) : listNotifications(listQuery()),
      platform === null ? Promise.resolve(null) : listPlatformNotifications(platformQuery()),
      // 类目未读数与当前筛选无关（一次拿九类），失败只影响角标，不影响列表本身。
      getNotificationUnreadCounts(),
    ])
    if (generation !== listGeneration) return
    // 社交流是主列表：失败必须让用户看到重试；平台流失败只降级平台部分，不拖垮社交列表。
    if (socialResult.status === 'rejected') throw socialResult.reason
    if (social === null && platformResult.status === 'rejected') throw platformResult.reason
    if (platformResult.status === 'rejected') {
      platformLoadError.value = errorTextOf(platformResult.reason, t('mini.notificationsPanel.platformLoadFailed'))
    }
    const page = socialResult.status === 'fulfilled' ? socialResult.value : null
    const platformPage = platformResult.status === 'fulfilled' ? platformResult.value : null
    items.value = page?.items ?? []
    nextCursor.value = page?.nextCursor ?? null
    hasMore.value = Boolean(page?.hasMore && page.nextCursor !== null)
    platformItems.value = platformPage?.items ?? []
    platformNextCursor.value = platformPage?.nextCursor ?? null
    platformHasMore.value = Boolean(platformPage?.hasMore && platformPage.nextCursor !== null)
    const socialCount = typeof page?.unreadCount === 'number' ? page.unreadCount : null
    const platformCount = typeof platformPage?.unreadCount === 'number' ? platformPage.unreadCount : null
    // P2-10：聚合端点给了全量总数（两源九类）就直接用它；拉取失败才退回原来的
    // “列表响应 unreadCount” 口径（社交源缺总数时标“已加载范围”，不拿 0 冒充）。
    const aggregated = countsResult.status === 'fulfilled' ? countsResult.value : null
    if (aggregated) {
      categoryUnread.value = { ...aggregated.counts }
    }
    serverUnreadCount.value = aggregated
      ? aggregated.total
      : (social === null
        ? platformCount
        : (socialCount === null ? null : socialCount + (platformCount ?? 0)))
    // P1-11：本页过滤为空但仍有下一页时，不能进 empty（否则 loadMore 的 success 前置条件
    // 永远不成立，低频类目首屏空 = 死路）。保持 success，让底部"加载更多"可点。
    state.value = sortedItems.value.length > 0 || anyHasMore.value ? 'success' : 'empty'
    void resolveThumbs(items.value)
  } catch (cause) {
    if (generation !== listGeneration) return
    if (!silent) {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-notifications'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

/**
 * 翻页：两源游标各自前进（第十五轮）。
 *
 * 旧实现顺序 `await` 社交流再 `await` 平台流：社交流第二页 5xx 时整段抛进 catch，
 * 平台流那一页**根本没发请求**。更糟的是游标没前进，用户点"重试"只会再撞同一个错误，
 * 而平台流本该能翻的下一页永远拿不到——一条健康的数据源被另一条的故障锁死。
 * 现在两源各自结算：成功的那侧追加并推进游标，失败那侧保留游标等重试；
 * 任一失败都给出底部重试入口，但不再牵连另一侧。
 */
async function loadMore(): Promise<void> {
  if (loadingMore.value || state.value !== 'success') return
  const socialCursor = nextCursor.value
  const platformCursor = platformNextCursor.value
  if (socialCursor === null && platformCursor === null) return
  const generation = listGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const settled = await Promise.allSettled([
      socialCursor === null ? Promise.resolve(null) : listNotifications({ ...listQuery(), cursor: socialCursor }),
      platformCursor === null ? Promise.resolve(null) : listPlatformNotifications(platformQuery(platformCursor)),
    ])
    if (generation !== listGeneration) return
    const socialResult = settled[0]
    const platformResult = settled[1]
    if (socialResult.status === 'fulfilled' && socialResult.value) {
      const page = socialResult.value
      items.value = [...items.value, ...page.items]
      nextCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
      void resolveThumbs(page.items)
    }
    if (platformResult.status === 'fulfilled' && platformResult.value) {
      const page = platformResult.value
      platformItems.value = [...platformItems.value, ...page.items]
      platformNextCursor.value = page.nextCursor
      platformHasMore.value = page.hasMore && page.nextCursor !== null
    }
    // 失败侧游标保持不动（可重试）；成功侧已推进，重试时只会重发失败那条
    if (socialResult.status === 'rejected') {
      moreError.value = errorTextOf(socialResult.reason, t('mini.common.loadMoreFailed'))
    } else if (platformResult.status === 'rejected') {
      moreError.value = errorTextOf(platformResult.reason, t('mini.common.loadMoreFailed'))
    }
  } finally {
    loadingMore.value = false
    // 翻到到底仍一条都没有：这时才允许进 empty（首屏空但有下一页的场景已在 load() 保持 success）。
    if (sortedItems.value.length === 0 && !anyHasMore.value) {
      state.value = 'empty'
    }
  }
}

async function markRead(item: Notification): Promise<void> {
  if (item.read || markingIds.has(item.id)) return
  markingIds.add(item.id)
  const platform = platformIds.value.has(item.id)
  try {
    let markedCount = 1 // 单条标读返回 204
    if (!platform && item.memberIds?.length) {
      const receipt = await markNotificationBatchRead([...item.memberIds])
      markedCount = receipt.markedCount
    }
    else if (platform) await markPlatformNotificationRead(item.id)
    else await markNotificationRead(item.id)
    invalidateBadge()
    const list = platform ? platformItems.value : items.value
    const target = list.find(candidate => candidate.id === item.id)
    if (target && (target.memberIds ?? [target.id]).every(id => (item.memberIds ?? [item.id]).includes(id))) {
      target.read = true
      target.unreadMemberCount = 0
    }
    if (serverUnreadCount.value !== null) {
      serverUnreadCount.value = Math.max(0, serverUnreadCount.value - markedCount)
    }
    const previous = categoryUnread.value[item.category]
    if (typeof previous === 'number') {
      categoryUnread.value = { ...categoryUnread.value, [item.category]: Math.max(0, previous - markedCount) }
    }
    await refreshUnreadCounts()
  } catch {
    // 标记已读失败：静默保留未读态，不弹 toast（页面即将跳转，弹窗会在跳转后才出现，体验差）
  } finally {
    markingIds.delete(item.id)
  }
}

/**
 * 后端 route 字段归一化（REST 列表自 PMX-P1-12 起在举报结果通知上带 /v2/pages/reports/index）。
 * WS 扇出帧里其实**有** route（`RedisWsNotificationChannelAdapter.toJson` 就写了这个键），
 * 但这条帧在本项目没有任何消费方：小程序唯一的 socket 消费者是私信页，而通知帧与聊天帧**同一个
 * `type: "chat.message"`**（服务端两种推送都走 `V2RealtimeJson.chatPush`），私信页按
 * `message.conversationId === 当前会话` 过滤 ⇒ 通知帧没有 conversationId，在那一条判据上被静默丢掉。
 * 所以实时推送此前只是"服务端往 Redis 多写一条"，结论与路由要等下一次 GET /notifications 才拿得到。
 * #55 的缺口是这条链没有消费端，不是负载缺字段——消费端落在
 * `services/realtime-notify.ts`（按 `message.notificationId` 识别，不看 type），现读与定性见台账 §103.7。
 * 后端 route 是微信订阅消息落地页路径，形如 `/pages/errand/order-detail/index?id=...`，
 * 与 V2 实际路由（/v2/pages-trade/**）不一致，这里做前缀映射到 V2 真页面；
 * 已经是 `/v2/` 前缀的直接信任。无法映射的 route 不用，回退到按类目派生。
 */
/**
 * 把服务端 route 里的评论锚点（`#c-{commentId}`）换成详情页能读的 `commentId=` 查询参数。
 * H5 hash 路由会吞掉 `#c-`，weapp navigateTo 不认片段——只用在这里做归一化，不另拼路径。
 */
function contentRouteWithAnchor(raw: string): string {
  if (!raw.startsWith('/v2/pages/content-detail/index')) return raw
  const hashIndex = raw.indexOf('#c-')
  if (hashIndex < 0) return raw
  const commentId = raw.slice(hashIndex + 3).split(/[&#]/)[0] ?? ''
  if (!commentId) return raw.slice(0, hashIndex)
  const beforeHash = raw.slice(0, hashIndex)
  if (beforeHash.includes('commentId=')) return beforeHash
  const idMatch = /(?:^|\?)id=([^&]+)/.exec(beforeHash)
  const contentId = idMatch?.[1] ? decodeURIComponent(idMatch[1]) : ''
  return contentId ? contentDetailPath(contentId, commentId) : beforeHash
}

function normalizedRoute(item: Notification): string {
  const raw = (item as Notification & { route?: string }).route
  if (typeof raw !== 'string' || !raw) return ''
  if (raw.startsWith('/v2/')) return contentRouteWithAnchor(raw)
  if (raw.startsWith('/pages/errand/order-detail/')) {
    const id = raw.split('id=')[1] ?? ''
    return id ? `/v2/pages-trade/errand-order/index?id=${encodeURIComponent(id)}` : ''
  }
  if (raw.startsWith('/pages/secondhand/order-detail/')) {
    // secondhand-order 页按 listingId 加载，orderId 不能直开详情：落到买家订单列表兜底
    return '/v2/pages-trade/secondhand-order/index?tab=BUYER'
  }
  if (raw.startsWith('/pages/profile/rider-cert')) {
    return '/v2/pages-trade/rider-onboarding/index'
  }
  return ''
}

/**
 * 按类目 + targetType/targetId/contentId 派生落地页（route 缺席时的兜底，与历史口径一致）。
 * 交易类（TRADE）：跑腿订单按 targetId 开详情；二手订单页只接受 listingId，orderId 不能
 * 直开，落到买家订单列表。
 */
function derivedDestination(item: Notification): string {
  const targetId = item.targetId ?? ''
  if (item.targetType === 'listing' && targetId) {
    return `/v2/pages-trade/secondhand-order/index?listingId=${encodeURIComponent(targetId)}&__lc=native`
  }
  if (item.targetType === 'legacy_listing') {
    return '/v2/pages-trade/secondhand-order/index?tab=MINE'
  }
  if (item.targetType === 'legacy_comment') {
    return '/v2/pages-trade/legacy-comments/index'
  }
  if (item.targetType === 'legacy_forum_comment') {
    return '/v2/pages-trade/legacy-forum-comments/index'
  }
  if ((item.category === 'COMMENT' || item.category === 'REPLY') && item.contentId) {
    // 评论/回复通知的 targetId 就是被评论/被回复的那条评论（服务端 targetType=COMMENT）：
    // 带进 commentId，详情页据此滚动到该楼并闪一下（此前完全丢弃，点进去只能看到帖子开头）。
    const anchored = item.targetType === 'COMMENT' && targetId ? targetId : undefined
    return contentDetailPath(item.contentId, anchored)
  }
  // 组局通知（P0-8）：服务端已下发 /v2/ 路由；route 缺席时按承载帖兜底
  if (item.category === 'PARTY' && item.contentId) {
    return contentDetailPath(item.contentId)
  }
  if (item.category === 'REACTION') {
    // 评论被赞：targetId 是评论、contentId 是承载帖子，按评论锚点进详情；
    // 帖子被赞：targetId 可能只给 contentId（或干脆缺席），统一回退 contentId，
    // 并带 focus=actors 直达"谁赞过"名单——此前 REACTION 只认 targetId，缺 targetId 就静默不跳。
    if (item.targetType === 'COMMENT' && item.contentId) {
      return contentDetailPath(item.contentId, targetId || undefined)
    }
    const landing = targetId || item.contentId
    return landing ? contentDetailPath(landing, undefined, 'actors') : ''
  }
  if (item.category === 'DM' && targetId) {
    return `/v2/pages/chat/index?id=${targetId}`
  }
  if (item.category === 'FOLLOW' && item.actorIds && item.actorIds.length > 0) {
    return `/v2/pages/user-profile/index?userId=${item.actorIds[0]}`
  }
  if (item.category === 'TRADE') {
    if (item.targetType === 'ERRAND_ORDER' && targetId) {
      return `/v2/pages-trade/errand-order/index?id=${encodeURIComponent(targetId)}`
    }
    if (item.targetType === 'SECONDHAND_ORDER') {
      return '/v2/pages-trade/secondhand-order/index?tab=BUYER'
    }
  }
  return ''
}

/** 帖子被赞：无论 route 来自服务端还是本地派生，都附带 focus=actors 直达互动名单。 */
function withReactionActorsFocus(item: Notification, route: string): string {
  if (!route || item.category !== 'REACTION' || item.targetType === 'COMMENT') return route
  if (!route.startsWith('/v2/pages/content-detail/index?')) return route
  if (/(?:^|[?&])focus=/.test(route)) return route
  return `${route}&focus=actors`
}

/** 跳转目标页；失败（页面不存在/路由拒绝）toast 兜底，不静默吞掉。 */
function navigateSafely(url: string): void {
  if (!url) return
  const result = Taro.navigateTo?.({ url })
  // H5/部分宿主 navigateTo 可能同步抛错或返回 rejected promise
  Promise.resolve(result)
    .catch(() => {
      feigeToast(t('mini.misc.pageOpenFailed'))
    })
}

/**
 * 点通知 = 标记已读 + 跳转目标（论坛 P1-20：此前点击只标已读，回访链路断裂）。
 * 优先用后端下发的 route（归一化到 V2 路由）；route 缺席时按类目派生：
 * 评论/回复类通知跳 contentId（承载内容的帖子；targetId 是具体评论），目标已删（410
 * CONTENT_DELETED）或不存在（404）时，详情页按 `isResourceGone` 归入"内容不存在或已删除"
 * 终态容错——不给重试键，因为重试按多少次都还是同一个答案；私信 targetId 即会话 ID；
 * 交易类跳对应订单页；其余类目契约没有落地页，不跳不猜。
 */
function openNotification(item: Notification): void {
  void markRead(item)
  const route = withReactionActorsFocus(item, normalizedRoute(item) || derivedDestination(item))
  if (route) navigateSafely(route)
}

function toggleUnreadOnly(): Promise<void> {
  unreadOnly.value = !unreadOnly.value
  return load()
}

// ---------- Threads 活动行三件套：灰色摘要 / 首图缩略 / 行内关注 ----------

/**
 * 首图缩略：mediaId 换短时链（与 feed 封面同一通道，访问判定在媒体下载端点）。
 * 失败不渲染缩略、不打断列表；同 mediaId 只换一次。
 */
const thumbUrls = ref<Record<string, string>>({})
let thumbGeneration = 0

function thumbUrlOf(item: Notification): string {
  return item.mediaId ? thumbUrls.value[item.mediaId] ?? '' : ''
}

async function resolveThumbs(list: Notification[]): Promise<void> {
  const generation = ++thumbGeneration
  // 并发池限制为 4：通知列表 20 条一次性全扇出会争抢弱网带宽，压到有界后峰值可预期。
  const targets = list.filter((item) => item.mediaId && !thumbUrls.value[item.mediaId])
  await mapWithConcurrency(targets, 4, async (item) => {
    try {
      const download = await getMediaDownloadUrl(item.mediaId!)
      if (generation === thumbGeneration) {
        thumbUrls.value = { ...thumbUrls.value, [item.mediaId!]: download.url }
      }
    } catch { /* 拉取失败：该行省略缩略图 */ }
  })
}

/** 关注类通知的行内按钮（Threads 口径）：单操作者且服务端给了 following 初始态。 */
interface FollowTarget { actorId: string; following: boolean }

function followTargetOf(item: Notification): FollowTarget | null {
  if (item.category !== 'FOLLOW') return null
  const actor = actorsOf(item)[0]
  if (!actor || typeof (item.actors ?? [])[0]?.following !== 'boolean') return null
  return { actorId: actor.actorId, following: Boolean((item.actors ?? [])[0]?.following) }
}

/** 关注/取关：以 setFollow 返回为准回写该行按钮；失败 toast 且不翻转。 */
async function toggleFollow(item: Notification): Promise<void> {
  const target = followTargetOf(item)
  if (!target || followPendingId.value) return
  followPendingId.value = target.actorId
  try {
    const result = await setFollow({ targetUserId: target.actorId, follow: !target.following })
    if (item.actors && item.actors[0]) {
      item.actors = [{ ...item.actors[0], following: result.following }, ...item.actors.slice(1)]
    }
    feigeToast(result.following ? t('mini.common.followed') : t('mini.common.unfollowed'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.followFailed')))
  } finally {
    followPendingId.value = ''
  }
}

/**
 * 重新拉取按类目未读数（全部已读后回填服务端真值；失败保持上一份已知读数，不伪造 0）。
 */
async function refreshUnreadCounts(): Promise<void> {
  try {
    const result = await getNotificationUnreadCounts()
    categoryUnread.value = { ...result.counts }
    serverUnreadCount.value = result.total
  } catch { /* 角标回填失败只影响角标，不打断列表操作 */ }
}

/**
 * 全部已读（论坛 P3-8/Phase 1）：走服务端 PUT /notifications/read-all，
 * 以返回的 markedCount 为准扣减未读数；失败 toast，未读数不动（事实不提前翻转）。
 *
 * 两个来源是**两条独立的 read-all**（社交流 / 平台流端点不同），所以必须逐源结算：
 * 旧实现用 `Promise.all`，任一侧 5xx 就整体进 catch ⇒ 另一侧服务端其实已经标了已读，
 * 界面却继续显示未读点、未读数也不减。用户点"全部已读"看到的是一半生效一半没生效，
 * 而且没有任何提示（下次进页才会被服务端事实纠正）。
 * 现在：两侧各结算各的读态与计数；只在一侧失败时弹"已读 N 条，另一部分来源未成功"，
 * 并回源一次让失败那侧的未读点回到真实状态。
 */
async function markAll(): Promise<void> {
  if (markingAll.value) return
  markingAll.value = true
  try {
    const sources: Array<{ name: 'social' | 'platform'; run: () => Promise<{ markedCount: number }> }> = []
    const category = activeCategory.value || undefined
    if (socialCategory() !== null) sources.push({ name: 'social', run: () => markAllNotificationsRead(undefined, category) })
    if (platformCategory() !== null) sources.push({ name: 'platform', run: () => markAllPlatformNotificationsRead(undefined, category) })
    if (sources.length === 0) return

    const settled = await Promise.allSettled(sources.map((source) => source.run()))
    invalidateBadge()
    let marked = 0
    let failed = 0
    let firstFailure: unknown = null
    settled.forEach((result, index) => {
      if (result.status === 'rejected') {
        failed += 1
        if (firstFailure === null) firstFailure = result.reason
        return
      }
      marked += Math.max(0, result.value.markedCount)
      // 只翻转该来源自己的列表；失败那侧保持未读点，等回源/用户重试
      if (sources[index]?.name === 'social') {
        items.value = items.value.map(item => !category || item.category === category ? { ...item, read: true, unreadMemberCount: 0 } : item)
      } else {
        platformItems.value = platformItems.value.map(item => !category || item.category === category ? { ...item, read: true, unreadMemberCount: 0 } : item)
      }
    })

    // 两侧全失败：不动任何本地读态与未读数（不把"没成功"画成"已清空"）
    if (failed === sources.length) {
      feigeToast(errorTextOf(firstFailure, t('mini.tpl.failed-to-mark-all-read')))
      return
    }

    await refreshUnreadCounts()
    if (failed > 0) {
      feigeToast(t('mini.tpl.partially-marked-read', { p1: marked }))
    } else {
      feigeToast(t('mini.tpl.p1-marked-read', { p1: marked }))
    }

    // 部分成功：静默回源一次，让失败那侧的未读点回到服务端真实状态（不打断已成功那侧的读态）
    if (unreadOnly.value) await load()
    else if (failed > 0) await load({ silent: true })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-mark-all-read')))
  } finally {
    markingAll.value = false
  }
}

defineExpose({
  state,
  errorText,
  items,
  platformItems,
  unreadOnly,
  unreadCount,
  serverUnreadCount,
  categoryUnread,
  hasMore,
  platformHasMore,
  loadingMore,
  moreError,
  markingAll,
  load,
  loadMore,
  markRead,
  openNotification,
  markAll,
  toggleUnreadOnly,
  toggleFollow,
  followPendingId,
  switchCategory,
  categoryLabel,
})

let unsubscribeRealtime: (() => void) | null = null
let realtimeTimer: ReturnType<typeof setTimeout> | null = null

/** 帧到 → 合并一次回源：连号通知只拉一次列表，不改任何读口径。 */
function scheduleRealtimeRefresh(): void {
  if (realtimeTimer !== null) return
  realtimeTimer = setTimeout(() => {
    realtimeTimer = null
    void load()
  }, 800)
}

// ---------- 管理待办入口（D4：权限驱动，收在通知里，不在"我的"挂固定入口） ----------
/**
 * 只有后台授予订单/二手审核能力的人，才在通知页看到一行"待处理"。
 * 这是"管理入口"与"不要昭示管理员身份"之间的折中：入口长在每个人都会打开的通知里，
 * 没有权限的人完全看不到；有权限的人点进去直接进处置页。
 */
const adminWorkVisible = computed(() => can('trade.orders') || can('errand.orders') || can('secondhand.review'))

function openAdminWork(): void {
  void Taro.navigateTo({ url: '/v2/pages-trade/admin-orders/index' })
}

onMounted(() => {
  void load()
  // 版式跟随后台；prop（独立页调试 query）已给定时不再请求，避免预览闪回设置值。
  if (!props.layout) {
    void loadNotifyLayout().then((next) => { remoteLayout.value = next })
  }
  // 能力是管理待办入口的唯一依据：进通知页顺手刷新一次（60s 缓存，命中时零请求）。
  void refreshAbilities()
  // #55：通知实时帧的消费端。服务端早就把 kind/title/body/route 扇进那条 socket，
  // 此前全仓没人读 ⇒ 面板只能等下一次进页或下拉才见新结论。帧到即回源，800ms 合并窗
  // 只防"连号通知打出一串请求"，不改变列表口径（回源走的还是原来那条 REST）。
  startRealtimeNotifications()
  unsubscribeRealtime = onRealtimeNotification(scheduleRealtimeRefresh)
})

onBeforeUnmount(() => {
  if (realtimeTimer !== null) {
    clearTimeout(realtimeTimer)
    realtimeTimer = null
  }
  unsubscribeRealtime?.()
  unsubscribeRealtime = null
})
</script>

<style lang="scss">
.v2-notify {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 28rpx;
  box-sizing: border-box;

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__body { display: flex; flex-direction: column; gap: 22rpx; }
  &__toolbar {
    display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  }
  &__toolbar-actions { display: flex; align-items: center; gap: 12rpx; }
  &__work {
    display: flex; align-items: center; gap: 18rpx;
    padding: 24rpx 26rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface); border: 1rpx solid var(--feige-border);
    transition: background-color 120ms ease;
  }
  &__work-icon { width: 36rpx; height: 36rpx; }
  &__work-copy { flex: 1; display: flex; flex-direction: column; gap: 6rpx; }
  &__work-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__work-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__work-arrow { width: 28rpx; height: 28rpx; }
  &__toggle--busy { opacity: 0.6; }
  &__unread { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__toggle {
    padding: 12rpx 26rpx; border-radius: var(--feige-radius-full); font-size: calc(24rpx * var(--feige-font-scale, 1));
    border: 1rpx solid var(--feige-border); color: var(--feige-text-secondary); background: var(--feige-surface);
    transition: color 120ms ease, background-color 120ms ease;
    &--on { border-color: transparent; color: var(--feige-primary); background: var(--feige-primary-soft); font-weight: 600; }
  }
  /* Threads /activity 筛选胶囊（2026-10-08 实测 390px 视口）：高 34px、左右内边距 16px、
     圆角 20px、激活反色；9 个业务类目比 Threads 6 个多，字号收到 28rpx 保横滚可读 */
  /* H5 的 Taro ScrollView 内核不自带 overflow，只有 white-space:nowrap 时
     11 个类目胶囊会把整页撑到 931px（页面 overflow:hidden 又把右侧直接裁掉，
     不出现横滚）。显式给横轴滚动，并隐藏滚动条保持 Threads 观感。 */
  &__chips {
    flex: none;
    width: 100%;
    box-sizing: border-box;
    white-space: nowrap;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
  }
  &__platform-error { display: block; padding: 8rpx 0 16rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__chip-row { display: inline-flex; gap: 16rpx; padding: 4rpx 4rpx 12rpx; }
  &__chip {
    display: flex; align-items: center;
    height: 68rpx; padding: 0 32rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); border: 2rpx solid transparent;
    text { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
    &--on { background: var(--feige-text); border-color: var(--feige-text); text { color: var(--feige-bg); } }
  }
  /* P2-10：类目未读角标；激活反色胶囊上仍用危险色保证对比。
     底色用 -solid：白字压 #ed4956 只有 3.69:1，而角标是 12.48px 加粗数字（最小字号档）。
     选择器必须带 `&__chip` 前缀（.v2-notify__chip .v2-notify__chip-badge，0-2-0）：
     上面的 `.v2-notify__chip taro-text-core`（0-1-1）会把它自己的文字色盖掉，
     实测浅色变成黑字压 #c22f3c（3.77:1）、深色白字压 #ff8a94（2.25:1），两档都不可读（2.33）。 */
  &__chip &__chip-badge {
    margin-left: 8rpx; padding: 0 10rpx; border-radius: var(--feige-radius-full);
    min-width: 30rpx; text-align: center;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 32rpx; font-weight: 700;
    color: var(--feige-on-danger); background: var(--feige-danger-solid);
  }

  /* ── 类目入口宫格（后台 notifications.layoutMode） ─────────────────────
     三种版式共用同一组 .v2-notify__tile，只改容器列数/行方向：
     grid   4×2  图标在上、白卡底
     bento  2×4  图标在左、标签在右的横向卡
     dock   5×2  无卡片底，圆形图标 + 下方小字，最轻
     入口高度全部写死为偶数 rpx 并 flex 居中，避免再出现"父行高 + 子 text 小字号"的基线偏移。 */
  &__palette {
    display: grid;
    gap: 12rpx;
    padding: 4rpx 4rpx 18rpx;
    box-sizing: border-box;
  }
  &__palette--grid { grid-template-columns: repeat(4, minmax(0, 1fr)); }
  &__palette--bento { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  &__palette--dock { grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8rpx; }
  &__tile {
    position: relative;
    display: flex; align-items: center; justify-content: center;
    min-width: 0; box-sizing: border-box;
    border-radius: 22rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    transition: background-color 120ms ease, border-color 120ms ease, transform 120ms ease;
    &:active { transform: scale(0.97); }
  }
  &__palette--grid &__tile { flex-direction: column; gap: 10rpx; height: 118rpx; padding: 10rpx 6rpx; }
  &__palette--bento &__tile {
    flex-direction: row; justify-content: flex-start;
    gap: 16rpx; height: 92rpx; padding: 0 20rpx;
  }
  &__palette--dock &__tile {
    flex-direction: column; gap: 8rpx; height: 104rpx;
    padding: 0; background: transparent; border-color: transparent;
  }
  &__tile--on {
    background: var(--feige-primary-soft);
    border-color: color-mix(in srgb, var(--feige-primary) 34%, transparent);
  }
  &__palette--dock &__tile--on { background: transparent; border-color: transparent; }
  &__tile-icon-wrap {
    position: relative;
    display: flex; align-items: center; justify-content: center;
    flex: none;
    width: 58rpx; height: 58rpx; border-radius: 50%;
    background: var(--feige-surface-muted);
  }
  &__palette--bento &__tile-icon-wrap { width: 56rpx; height: 56rpx; }
  &__palette--dock &__tile-icon-wrap {
    width: 66rpx; height: 66rpx;
    box-shadow: 0 4rpx 12rpx rgba(15, 23, 42, 0.06);
  }
  &__tile--on &__tile-icon-wrap { background: var(--feige-surface); }
  &__tile-icon { width: 34rpx; height: 34rpx; }
  &__tile-label {
    display: block;
    max-width: 100%;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    line-height: 1.2;
    color: var(--feige-text-secondary);
  }
  &__palette--bento &__tile-label { text-align: left; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__palette--dock &__tile-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__tile--on &__tile-label { color: var(--feige-primary); font-weight: 700; }
  &__tile-badge {
    position: absolute; top: -8rpx; right: -10rpx;
    margin-left: 0;
    min-width: 26rpx; padding: 0 8rpx;
    font-size: calc(20rpx * var(--feige-font-scale, 1)); line-height: 28rpx;
    box-sizing: border-box;
  }
  &__tile--more &__tile-icon-wrap { background: var(--feige-surface-muted); }
  &__more-grid {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 16rpx;
    padding: 8rpx 8rpx 24rpx;
    box-sizing: border-box;
  }
  &__more-tile {
    position: relative;
    display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10rpx;
    height: 124rpx; padding: 8rpx 6rpx; box-sizing: border-box;
    border-radius: 22rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    &--on { background: var(--feige-primary-soft); border-color: transparent; }
  }
  &__more-icon { width: 38rpx; height: 38rpx; }
  &__more-label {
    display: block; max-width: 100%;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-text);
  }
  &__more-tile--on &__more-label { color: var(--feige-primary); }
  &__list { display: flex; flex-direction: column; }
  &__item {
    padding: 20rpx 4rpx;
    display: flex; flex-direction: column;
    &:active { background: var(--feige-surface-muted); }
  }
  &__item-row { display: flex; align-items: center; gap: 18rpx; }
  &__item-main { flex: 1; min-width: 0; }
  /* Threads 活动行文案：时间紧随标题行内（非右对齐），灰色小字 */
  &__title-row { display: flex; align-items: baseline; gap: 14rpx; min-width: 0; }
  &__avatar { flex-shrink: 0; display: flex; align-items: center; justify-content: center; }
  &__bell { width: 34rpx; height: 34rpx; opacity: 0.85; }
  &__stack { display: flex; align-items: center; flex-shrink: 0; }
  &__stack-avatar {
    border: 3rpx solid var(--feige-bg);
    color: var(--feige-accent-contrast); font-weight: 700;
    display: flex; align-items: center; justify-content: center;
    &:not(:first-child) { margin-left: -16rpx; }
  }
  &__stack-more {
    margin-left: -16rpx;
    width: 56rpx; height: 56rpx; border-radius: 50%;
    background: var(--feige-surface-muted); border: 3rpx solid var(--feige-bg);
    color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
    display: flex; align-items: center; justify-content: center;
    box-sizing: border-box;
  }
  /* 未读点：Threads/IG 未读蓝（--feige-unread），未读行才渲染 */
  &__dot {
    width: 14rpx; height: 14rpx; border-radius: 50%; flex-shrink: 0;
    background: var(--feige-surface-muted);
    &--on { background: var(--feige-unread); }
  }
  /* 内容摘要（Threads 活动行灰色预览）：单行省略，服务端已按读者权限裁决 */
  &__snippet {
    display: block;
    margin-top: 4rpx;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  /* 行内关注/已关注（Threads 口径）：小反色胶囊，已关注转灰底 */
  &__follow {
    flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    box-sizing: border-box;
    padding: 0 26rpx; height: 58rpx;
    border-radius: var(--feige-radius-full);
    background: var(--feige-text);
    text { display: block; line-height: 1; font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-bg); }
    &--on {
      background: var(--feige-surface-muted);
      text { color: var(--feige-text-secondary); }
    }
    &--busy { opacity: 0.6; }
  }
  /* 承载内容首图缩略（Threads 活动行右侧）：96rpx 圆角方 */
  &__thumb {
    width: 96rpx; height: 96rpx; flex-shrink: 0;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
  }
  &__time { flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  /* 标题：一行活动文案，时间列 flex-shrink:0 保持不被挤没。
     此前 `flex:0 1 auto` + `overflow-wrap:anywhere` 会把长 handle 压到很窄，
     "linxiaoman 回复了你的评论" 被拆成两行、缩略图再占一列，整行看起来是竖排。
     现在标题吃满剩余宽度并单行省略，缩略图/未读点仍留在行尾。 */
  &__title {
    flex: 1 1 auto; min-width: 0;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
    word-break: break-word; overflow-wrap: anywhere;
  }
}
</style>
