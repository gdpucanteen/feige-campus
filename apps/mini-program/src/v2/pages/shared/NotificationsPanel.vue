<template>
  <view class="v2-notify">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.common.loading') }}</text></view>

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

      <!-- Threads /activity 顶部类目筛选胶囊（2026-10-08 实测：全部/关注/回复/提及/引用/转发 横滚） -->
      <scroll-view class="v2-notify__chips" scroll-x :show-scrollbar="false">
        <view class="v2-notify__chip-row">
          <view
            v-for="chip in categoryChips"
            :key="chip.value"
            class="v2-notify__chip feige-press"
            :class="{ 'v2-notify__chip--on': activeCategory === chip.value }"
            @tap="switchCategory(chip.value)"
          >
            <text>{{ chip.label }}</text>
          </view>
        </view>
      </scroll-view>

      <view v-if="state === 'empty'" class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-bell-indigo v2-notify__empty-glyph" /></view>
        <text class="feige-empty__title">{{ unreadOnly ? t('mini.tpl.no-unread-notifications-switch-back-to-see-all') : t('mini.tpl.no-notifications-yet') }}</text>
        <text class="feige-empty__copy">{{ t('mini.notificationsPanel.emptyCopy') }}</text>
      </view>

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
            </view>
            <!-- 关注类通知（Threads 口径）：行内关注/已关注按钮，态来自 actors[].following -->
            <view
              v-if="followTargetOf(item)"
              class="v2-notify__follow feige-press"
              :class="{ 'v2-notify__follow--on': followTargetOf(item)!.following }"
              @tap.stop="toggleFollow(item)"
            >
              <text>{{ followTargetOf(item)!.following ? t('mini.tpl.following') : t('mini.tpl.follow') }}</text>
            </view>
            <image
              v-else-if="thumbUrlOf(item)"
              class="v2-notify__thumb"
              :src="thumbUrlOf(item)"
              mode="aspectFill"
              lazy-load
            />
            <view v-if="!item.read" class="v2-notify__dot v2-notify__dot--on" />
          </view>
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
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
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { mapWithConcurrency } from '../../shared/concurrency'
import {
  getMediaDownloadUrl,
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
  setFollow,
  type Notification,
} from '../../services/api/content'
import { errorTextOf, relativeTimeCn as relativeTimeOf, describePageError, type PageErrorKind, type PagePhase } from './page-utils'
import FeigeErrorPhase from './FeigeErrorPhase.vue'
import { contentDetailPath } from './content-status'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

// 枚举来源：schema NotificationCategory（COMMENT/REPLY/REACTION/FOLLOW/DM/SYSTEM/TRADE/VERIFICATION/REMINDER）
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
const serverUnreadCount = ref<number | null>(null)

// M7：列表代际守卫。switchCategory / toggleUnreadOnly 触发 load() 时自增，
// 使在途的 loadMore() 旧响应不得再 append 进新类目的列表（否则旧类目尾页会污染新类目）。
let listGeneration = 0

// ---------- 类目筛选 chips（对标 /activity 顶部横滚胶囊） ----------
const activeCategory = ref('')

const categoryChips = computed(() => ([
  { value: '', label: t('mini.common.all') },
  ...Object.entries(CATEGORY_LABELS).map(([value, label]) => ({ value, label })),
]))

function switchCategory(value: string): void {
  if (activeCategory.value === value) return
  activeCategory.value = value
  void load()
}

const unreadCount = computed(() => {
  if (serverUnreadCount.value !== null) return serverUnreadCount.value
  return items.value.reduce((sum, item) => (item.read ? sum : sum + 1), 0)
})

function categoryLabel(category: Notification['category']): string {
  return CATEGORY_LABELS[category] ?? category
}

/** Threads 活动页口径：信任服务端下发的时间倒序，前端不再重排（避免分页拼接时顺序抖动）。 */
const sortedItems = computed(() => items.value)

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
  // 类目筛选 chips：'' = 全部，不传参数
  if (activeCategory.value) query.category = activeCategory.value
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
  try {
    const page = await listNotifications(listQuery())
    if (generation !== listGeneration) return
    items.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    if (typeof page.unreadCount === 'number' && page.unreadCount >= 0) serverUnreadCount.value = page.unreadCount
    state.value = items.value.length > 0 ? 'success' : 'empty'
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

async function loadMore(): Promise<void> {
  if (!nextCursor.value || loadingMore.value || state.value !== 'success') return
  const generation = listGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listNotifications({ ...listQuery(), cursor: nextCursor.value })
    if (generation !== listGeneration) return
    items.value = [...items.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    if (typeof page.unreadCount === 'number' && page.unreadCount >= 0) serverUnreadCount.value = page.unreadCount
    void resolveThumbs(page.items)
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

async function markRead(item: Notification): Promise<void> {
  if (item.read || markingIds.has(item.id)) return
  markingIds.add(item.id)
  try {
    const updated = await markNotificationRead(item.id)
    const target = items.value.find((candidate) => candidate.id === item.id)
    if (target) target.read = updated.read ?? true
    if (serverUnreadCount.value !== null) serverUnreadCount.value = Math.max(0, serverUnreadCount.value - 1)
  } catch {
    // 标记已读失败：静默保留未读态，不弹 toast（页面即将跳转，弹窗会在跳转后才出现，体验差）
  } finally {
    markingIds.delete(item.id)
  }
}

/**
 * 后端 route 字段归一化（V111：WS 站内推送负载已带 route；REST 列表暂未带）。
 * 后端 route 是微信订阅消息落地页路径，形如 `/pages/errand/order-detail/index?id=...`，
 * 与 V2 实际路由（/v2/pages-trade/**）不一致，这里做前缀映射到 V2 真页面；
 * 已经是 `/v2/` 前缀的直接信任。无法映射的 route 不用，回退到按类目派生。
 */
function normalizedRoute(item: Notification): string {
  const raw = (item as Notification & { route?: string }).route
  if (typeof raw !== 'string' || !raw) return ''
  if (raw.startsWith('/v2/')) return raw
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
  if ((item.category === 'COMMENT' || item.category === 'REPLY') && item.contentId) {
    return contentDetailPath(item.contentId)
  }
  if (item.category === 'REACTION' && targetId) {
    // 评论被赞的通知 targetId 是评论 ID、contentId 才是承载帖子（服务端反应通知口径）：
    // 拿评论 ID 当内容 ID 会落"内容不存在或已删除"，按 targetType 分流（论坛审查 2026-10-01 P1-N5）。
    const landing = item.targetType === 'COMMENT' && item.contentId ? item.contentId : targetId
    return contentDetailPath(landing)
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

/** 跳转目标页；失败（页面不存在/路由拒绝）toast 兜底，不静默吞掉。 */
function navigateSafely(url: string): void {
  if (!url) return
  const result = Taro.navigateTo?.({ url })
  // H5/部分宿主 navigateTo 可能同步抛错或返回 rejected promise
  Promise.resolve(result)
    .catch(() => {
      Taro.showToast({ title: t('mini.misc.pageOpenFailed'), icon: 'none' })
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
  const route = normalizedRoute(item) || derivedDestination(item)
  if (route) navigateSafely(route)
}

function toggleUnreadOnly(): void {
  unreadOnly.value = !unreadOnly.value
  void load()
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
  if (!target) return
  try {
    const result = await setFollow({ targetUserId: target.actorId, follow: !target.following })
    if (item.actors && item.actors[0]) {
      item.actors = [{ ...item.actors[0], following: result.following }, ...item.actors.slice(1)]
    }
    Taro.showToast({ title: result.following ? t('mini.common.followed') : t('mini.common.unfollowed'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.common.followFailed')), icon: 'none' })
  }
}

/**
 * 全部已读（论坛 P3-8/Phase 1）：走服务端 PUT /notifications/read-all，
 * 以返回的 markedCount 为准扣减未读数；失败 toast，未读数不动（事实不提前翻转）。
 */
async function markAll(): Promise<void> {
  if (markingAll.value) return
  markingAll.value = true
  try {
    const receipt = await markAllNotificationsRead()
    if (serverUnreadCount.value !== null) {
      serverUnreadCount.value = Math.max(0, serverUnreadCount.value - receipt.markedCount)
    }
    items.value = items.value.map((item) => ({ ...item, read: true }))
    if (unreadOnly.value) await load()
    Taro.showToast({ title: t('mini.tpl.p1-marked-read', { p1: (receipt.markedCount) }), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.tpl.failed-to-mark-all-read')), icon: 'none' })
  } finally {
    markingAll.value = false
  }
}

defineExpose({
  state,
  errorText,
  items,
  unreadOnly,
  unreadCount,
  serverUnreadCount,
  hasMore,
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
  switchCategory,
  categoryLabel,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-notify {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  box-sizing: border-box;

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__body { display: flex; flex-direction: column; gap: 22rpx; }
  &__toolbar {
    display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  }
  &__toolbar-actions { display: flex; align-items: center; gap: 12rpx; }
  &__toggle--busy { opacity: 0.6; }
  &__unread { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__toggle {
    padding: 12rpx 26rpx; border-radius: var(--feige-radius-full); font-size: calc(24rpx * var(--feige-font-scale, 1));
    border: 1rpx solid var(--feige-border); color: var(--feige-text-secondary); background: var(--feige-surface);
    transition: color 120ms ease, background-color 120ms ease;
    &--on { border-color: transparent; color: var(--feige-primary); background: var(--feige-primary-soft); font-weight: 600; }
  }
  /* Threads /activity 筛选胶囊（2026-10-08 实测 390px 视口）：高 34px、左右内边距 16px、
     圆角 20px、激活反色；9 个业务类目比 Threads 6 个多，字号收到 28rpx 保横滚可读 */
  &__chips { flex: none; width: 100%; white-space: nowrap; }
  &__chip-row { display: inline-flex; gap: 16rpx; padding: 4rpx 4rpx 12rpx; }
  &__chip {
    display: flex; align-items: center;
    height: 68rpx; padding: 0 32rpx; border-radius: 40rpx;
    background: var(--feige-surface-muted); border: 2rpx solid transparent;
    text { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
    &--on { background: var(--feige-text); border-color: var(--feige-text); text { color: var(--feige-bg); } }
  }
  &__list { display: flex; flex-direction: column; }
  &__item {
    padding: 20rpx 4rpx;
    display: flex; flex-direction: column;
    &:active { background: var(--feige-surface-muted); }
  }
  &__item-row { display: flex; align-items: center; gap: 18rpx; }
  &__item-main { flex: 1; min-width: 0; }
  /* Threads 活动行文案：时间紧随标题行内（非右对齐），灰色小字 */
  &__title-row { display: flex; align-items: baseline; gap: 14rpx; }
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
    color: var(--feige-text-secondary); font-size: calc(20rpx * var(--feige-font-scale, 1)); font-weight: 700;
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
    font-size: calc(25rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  /* 行内关注/已关注（Threads 口径）：小反色胶囊，已关注转灰底 */
  &__follow {
    flex-shrink: 0;
    padding: 0 26rpx; height: 58rpx; line-height: 58rpx;
    border-radius: var(--feige-radius-full);
    background: var(--feige-text);
    text { font-size: calc(23rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-bg); }
    &--on {
      background: var(--feige-surface-muted);
      text { color: var(--feige-text-secondary); }
    }
  }
  /* 承载内容首图缩略（Threads 活动行右侧）：96rpx 圆角方 */
  &__thumb {
    width: 96rpx; height: 96rpx; flex-shrink: 0;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
  }
  &__time { flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
}
</style>
