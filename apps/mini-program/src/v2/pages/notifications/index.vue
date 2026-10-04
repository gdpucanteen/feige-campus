<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-notify feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-notify__body">
      <!-- 分类切换：走服务端 category 参数（契约 NotificationCategory 九档），"全部"不带参数 -->
      <scroll-view class="v2-notify__chips" scroll-x>
        <view
          v-for="chip in CHIPS"
          :key="chip.key"
          class="v2-notify__chip feige-press"
          :class="{ 'v2-notify__chip--on': activeCategory === chip.key }"
          @tap="switchCategory(chip.key)"
        ><text>{{ chip.label }}</text></view>
      </scroll-view>

      <!-- 未读数是"本次已加载范围"的本地统计（契约事实见脚本注释），如实标注口径 -->
      <view class="v2-notify__toolbar">
        <text class="v2-notify__unread">未读 {{ unreadCount }} 条{{ unreadCaliber }}</text>
        <view class="v2-notify__toolbar-actions">
          <view
            v-if="unreadCount > 0"
            class="v2-notify__toggle"
            :class="{ 'v2-notify__toggle--busy': markingAll }"
            @tap="markAll"
          >
            <text>{{ markingAll ? '处理中…' : '全部已读' }}</text>
          </view>
          <view
            class="v2-notify__toggle"
            :class="{ 'v2-notify__toggle--on': unreadOnly }"
            @tap="toggleUnreadOnly"
          >
            <text>{{ unreadOnly ? '只看未读 · 开' : '只看未读 · 关' }}</text>
          </view>
        </view>
      </view>

      <view v-if="state === 'empty'" class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-bell-indigo v2-notify__empty-glyph" /></view>
        <text class="feige-empty__title">{{ emptyTitle }}</text>
        <text v-if="activeCategory !== 'ALL'" class="feige-empty__copy">该分类暂无通知，可切回「全部」看看别的。</text>
      </view>

      <view v-else class="v2-notify__list">
        <view
          v-for="item in items"
          :key="item.id"
          class="v2-notify__item"
          :class="{ 'v2-notify__item--unread': !item.read }"
          @tap="openNotification(item)"
        >
          <view class="v2-notify__row">
            <text class="v2-notify__dot" :class="{ 'v2-notify__dot--unread': !item.read }" />
            <text class="v2-notify__category">{{ categoryLabel(item.category) }}</text>
            <text class="v2-notify__time">{{ formatDateTime(item.createdAt) }}</text>
          </view>
          <text class="v2-notify__title">{{ item.title }}</text>
          <!-- body 是幻影字段（服务端从未下发，D10 删除）——标题即通知全文 -->
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">正在加载更多…</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">加载更多</view>
      <view v-else-if="state === 'success'" class="feige-more feige-more--end">没有更多通知了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：通知中心（/api/v2/notifications，GET 列表 + PUT /{id}/read 已读）。
 * 契约事实：
 *  - 列表参数 cursor/limit/unreadOnly/category；"只看未读"走服务端 unreadOnly 参数（真实接口参数）。
 *  - NotificationListResponse 契约有 unreadCount；共享 client 的 CursorPage 归一化会透传该字段，
 *    服务端给了就用服务端口径（全量未读），没给（异常/旧响应）才退回"已加载条目本地统计"
 *    并在 UI 标注口径，两种口径都不伪装。
 *  - 已读是显式写操作：点未读条目 → PUT /notifications/{id}/read，成功后才把本地条目置为已读；
 *    已读条目点击不发请求。标记失败 toast 服务端文案，条目保持未读（事实不提前翻转）。
 *  - 点击同时跳转目标（论坛 P1-20）：评论/回复按 contentId 进详情，赞按 targetId，
 *    私信进会话，关注进对方主页（openNotification 的类目路由表）。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { usePullDownRefresh, useReachBottom } from '@tarojs/taro'
import { listNotifications, markAllNotificationsRead, markNotificationRead, type Notification } from '../../services/api/content'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// 枚举来源：schema NotificationCategory（COMMENT/REPLY/REACTION/FOLLOW/DM/SYSTEM/TRADE/VERIFICATION/REMINDER）
const CATEGORY_LABELS: Record<Notification['category'], string> = {
  COMMENT: '评论',
  REPLY: '回复',
  REACTION: '赞与表态',
  FOLLOW: '关注',
  DM: '私信',
  SYSTEM: '系统通知',
  TRADE: '交易',
  VERIFICATION: '认证',
  REMINDER: '提醒',
}

// chip 顺序 = 契约 NotificationCategory 的声明顺序（openapi.yaml:5004）；"全部"是不带 category 的默认态
const CATEGORY_ORDER: Notification['category'][] = ['COMMENT', 'REPLY', 'REACTION', 'FOLLOW', 'DM', 'SYSTEM', 'TRADE', 'VERIFICATION', 'REMINDER']
const CHIPS: Array<{ key: Notification['category'] | 'ALL'; label: string }> = [
  { key: 'ALL', label: '全部' },
  ...CATEGORY_ORDER.map((key) => ({ key, label: CATEGORY_LABELS[key] })),
]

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
const activeCategory = ref<Notification['category'] | 'ALL'>('ALL')
// 切 chip 会让在飞请求与新请求竞态：世代号丢弃过期响应（同 feed 口径）
let loadGeneration = 0
const markingIds = new Set<string>()
const markingAll = ref(false)
const serverUnreadCount = ref<number | null>(null)

const unreadCount = computed(() => {
  if (serverUnreadCount.value !== null) return serverUnreadCount.value
  return items.value.reduce((sum, item) => (item.read ? sum : sum + 1), 0)
})

function categoryLabel(category: Notification['category']): string {
  return CATEGORY_LABELS[category] ?? category
}

function listQuery(): { limit: number; unreadOnly?: boolean; category?: Notification['category'] } {
  return {
    limit: PAGE_SIZE,
    ...(unreadOnly.value ? { unreadOnly: true } : {}),
    ...(activeCategory.value === 'ALL' ? {} : { category: activeCategory.value }),
  }
}

/** 服务端 unreadCount 是全量未读、不随 category 收窄（V2NotificationController.java:75），所以口径要跟着标出来。 */
const unreadCaliber = computed(() => {
  if (serverUnreadCount.value === null) return '（已加载范围）'
  return activeCategory.value === 'ALL' ? '' : '（不限当前分类）'
})

const emptyTitle = computed(() => {
  if (unreadOnly.value) return '没有未读通知了，可切回查看全部'
  return activeCategory.value === 'ALL' ? '暂无通知' : '该分类暂无通知，可切回「全部」查看'
})

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  const generation = ++loadGeneration
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  try {
    const page = await listNotifications(listQuery())
    if (generation !== loadGeneration) return
    items.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    if (typeof page.unreadCount === 'number' && page.unreadCount >= 0) serverUnreadCount.value = page.unreadCount
    state.value = items.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    if (!silent) {
      const info = describePageError(cause, '通知加载失败')
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || loadingMore.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listNotifications({ ...listQuery(), cursor: nextCursor.value })
    if (generation !== loadGeneration) return
    items.value = [...items.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    if (typeof page.unreadCount === 'number' && page.unreadCount >= 0) serverUnreadCount.value = page.unreadCount
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    if (generation === loadGeneration) loadingMore.value = false
  }
}

/**
 * 切分类 = 换筛选坐标系：整页重取、游标按新类重置，翻页必须沿用当前 category
 * （全量列表的游标落到分类页上会跳位）。重复点当前 chip 不重发请求。
 */
async function switchCategory(category: Notification['category'] | 'ALL'): Promise<void> {
  if (category === activeCategory.value) return
  activeCategory.value = category
  await load()
}

async function markRead(item: Notification): Promise<void> {
  if (item.read || markingIds.has(item.id)) return
  markingIds.add(item.id)
  try {
    const updated = await markNotificationRead(item.id)
    const target = items.value.find((candidate) => candidate.id === item.id)
    if (target) target.read = updated.read ?? true
    if (serverUnreadCount.value !== null) serverUnreadCount.value = Math.max(0, serverUnreadCount.value - 1)
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '标记已读失败'), icon: 'none' })
  } finally {
    markingIds.delete(item.id)
  }
}

/**
 * 点通知 = 标记已读 + 跳转目标（论坛 P1-20：此前点击只标已读，回访链路断裂）。
 * 评论/回复类通知跳 contentId（承载内容的帖子；targetId 是具体评论），目标已删时
 * 详情页渲染"内容不存在或已删除"空态容错；私信 targetId 即会话 ID；其余类目契约
 * 没有落地页，不跳不猜。
 */
function openNotification(item: Notification): void {
  void markRead(item)
  const targetId = item.targetId ?? ''
  if ((item.category === 'COMMENT' || item.category === 'REPLY') && item.contentId) {
    void Taro.navigateTo?.({ url: `/v2/pages/content-detail/index?id=${item.contentId}` })
    return
  }
  if (item.category === 'REACTION' && targetId) {
    // 评论被赞的通知 targetId 是评论 ID、contentId 才是承载帖子（服务端反应通知口径）：
    // 拿评论 ID 当内容 ID 会落"内容不存在或已删除"，按 targetType 分流（论坛审查 2026-10-01 P1-N5）。
    const landing = item.targetType === 'COMMENT' && item.contentId ? item.contentId : targetId
    void Taro.navigateTo?.({ url: `/v2/pages/content-detail/index?id=${landing}` })
    return
  }
  if (item.category === 'DM' && targetId) {
    void Taro.navigateTo?.({ url: `/v2/pages/chat/index?id=${targetId}` })
    return
  }
  if (item.category === 'FOLLOW' && item.actorIds && item.actorIds.length > 0) {
    void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${item.actorIds[0]}` })
  }
}

function toggleUnreadOnly(): void {
  unreadOnly.value = !unreadOnly.value
  void load()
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
    Taro.showToast({ title: `已读 ${receipt.markedCount} 条`, icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '全部已读失败'), icon: 'none' })
  } finally {
    markingAll.value = false
  }
}

useReachBottom(() => void loadMore())

defineExpose({
  state,
  errorText,
  items,
  unreadOnly,
  activeCategory,
  nextCursor,
  unreadCaliber,
  emptyTitle,
  unreadCount,
  serverUnreadCount,
  hasMore,
  loadingMore,
  moreError,
  load,
  loadMore,
  markRead,
  openNotification,
  markAll,
  markingAll,
  toggleUnreadOnly,
  switchCategory,
  categoryLabel,
})

onMounted(() => {
  void load()
})

// 下拉刷新：整页重拉（未读数以服务端 unreadCount 为准）并收起下拉动画
usePullDownRefresh(() => {
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})
</script>

<style lang="scss">
.v2-notify {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  box-sizing: border-box;

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body { display: flex; flex-direction: column; gap: 22rpx; }
  /* 分类 chip 轨：一行横滑（Threads 口径），配色沿用 &__toggle 同一族 */
  &__chips { width: 100%; white-space: nowrap; }
  &__chip {
    display: inline-flex; align-items: center; padding: 12rpx 26rpx; margin-right: 12rpx;
    border-radius: var(--feige-radius-full); font-size: calc(24rpx * var(--feige-font-scale, 1));
    border: 1rpx solid var(--feige-border); color: var(--feige-text-secondary); background: var(--feige-surface);
    text { color: var(--feige-text-secondary); }
    &--on {
      border-color: transparent; color: var(--feige-primary); background: var(--feige-primary-soft); font-weight: 600;
      text { color: var(--feige-primary); }
    }
  }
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
  &__list { display: flex; flex-direction: column; gap: 16rpx; }
  &__item {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 28rpx 30rpx;
    display: flex; flex-direction: column; gap: 12rpx;
    &--unread { border-left: 8rpx solid var(--feige-primary); }
  }
  &__row { display: flex; align-items: center; gap: 12rpx; }
  &__dot {
    width: 14rpx; height: 14rpx; border-radius: 50%; background: var(--feige-border-strong); flex-shrink: 0;
    &--unread { background: #ef4444; }
  }
  &__category {
    font-size: calc(20rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-primary); background: var(--feige-primary-soft);
    padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
  }
  &__time { margin-left: auto; font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__title { font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__text { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
}
</style>
