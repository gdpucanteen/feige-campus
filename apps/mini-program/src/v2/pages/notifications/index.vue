<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-notify feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-notify__body">
      <!-- 未读数是"本次已加载范围"的本地统计（契约事实见脚本注释），如实标注口径 -->
      <view class="v2-notify__toolbar">
        <text class="v2-notify__unread">未读 {{ unreadCount }} 条{{ serverUnreadCount === null ? '（已加载范围）' : '' }}</text>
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

      <!-- Threads 活动页式类目筛选 chips（对标 /activity 顶部的 全部/关注/回复… 横排） -->
      <scroll-view class="v2-notify__chips" scroll-x :show-scrollbar="false">
        <view class="v2-notify__chip-row">
          <view
            v-for="chip in categoryChips"
            :key="chip.value"
            class="v2-notify__chip"
            :class="{ 'v2-notify__chip--on': activeCategory === chip.value }"
            @tap="switchCategory(chip.value)"
          >
            <text>{{ chip.label }}</text>
          </view>
        </view>
      </scroll-view>

      <view v-if="state === 'empty'" class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-bell-indigo v2-notify__empty-glyph" /></view>
        <text class="feige-empty__title">{{ unreadOnly ? '没有未读通知了，可切回查看全部' : '暂无通知' }}</text>
      </view>

      <view v-else class="v2-notify__list">
        <template v-for="group in groupedItems" :key="group.category">
          <!-- Threads 活动页：按类型分组，组标题灰色小字 + 组内时间倒序 -->
          <text class="v2-notify__group-title">{{ categoryLabel(group.category) }}</text>
          <view
            v-for="item in group.items"
            :key="item.id"
            class="v2-notify__item"
            :class="{ 'v2-notify__item--unread': !item.read }"
            @tap="openNotification(item)"
          >
            <!-- Threads 活动行：操作者头像堆叠（≤3 个彩色圆 + "+N"）+ 聚合文案（标题）+ 相对时间 -->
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
              </view>
              <view v-if="!item.read" class="v2-notify__dot" />
            </view>
          </view>
        </template>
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
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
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

// ---------- 类目筛选 chips（对标 /activity 顶部：全部/关注/回复… 横排） ----------
const activeCategory = ref('')

const categoryChips = computed(() => ([
  { value: '', label: '全部' },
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

/** Threads 活动页式分组：同类目聚在一组（组标题=类目中文），组内时间倒序。 */
const groupedItems = computed(() => {
  const groups = new Map<Notification['category'], Notification[]>()
  for (const item of items.value) {
    const list = groups.get(item.category) ?? []
    list.push(item)
    groups.set(item.category, list)
  }
  return [...groups.entries()].map(([category, list]) => ({
    category,
    items: [...list].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)),
  }))
})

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

/** 相对时间（Threads 口径）。 */
function relativeTimeOf(iso: string | undefined): string {
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const diff = Date.now() - then
  if (diff < 60_000) return '刚刚'
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)}m`
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)}h`
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)}d`
  const date = new Date(then)
  return `${date.getMonth() + 1}月${date.getDate()}日`
}

function listQuery(): { limit: number; unreadOnly?: boolean; category?: string } {
  const query: { limit: number; unreadOnly?: boolean; category?: string } = { limit: PAGE_SIZE }
  if (unreadOnly.value) query.unreadOnly = true
  // 类目筛选 chips（对标 /activity）：'' = 全部，不传参数
  if (activeCategory.value) query.category = activeCategory.value
  return query
}

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  try {
    const page = await listNotifications(listQuery())
    items.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    if (typeof page.unreadCount === 'number' && page.unreadCount >= 0) serverUnreadCount.value = page.unreadCount
    state.value = items.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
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
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listNotifications({ ...listQuery(), cursor: nextCursor.value })
    items.value = [...items.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    if (typeof page.unreadCount === 'number' && page.unreadCount >= 0) serverUnreadCount.value = page.unreadCount
  } catch (cause) {
    moreError.value = errorTextOf(cause, '加载更多失败')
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
  &__list { display: flex; flex-direction: column; }
  &__group-title {
    display: block;
    padding: 28rpx 32rpx 8rpx;
    font-size: calc(23rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-text-tertiary);
  }
  &__item {
    padding: 14rpx 32rpx;
    display: flex; flex-direction: column;
    &:active { background: var(--feige-surface-muted); }
  }
  &__chips { flex: none; width: 100%; white-space: nowrap; }
  &__chip-row { display: inline-flex; gap: 14rpx; padding: 4rpx 4rpx 12rpx; }
  &__chip {
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); border: 2rpx solid transparent;
    text { font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
    &--on { background: var(--feige-text); border-color: var(--feige-text); text { color: var(--feige-bg); } }
  }
  &__item-row { display: flex; align-items: center; gap: 18rpx; }
  &__item-main { flex: 1; min-width: 0; }
  &__title-row { display: flex; align-items: baseline; gap: 14rpx; }
  &__avatar { flex-shrink: 0; display: flex; align-items: center; justify-content: center; }
  &__bell { width: 34rpx; height: 34rpx; opacity: 0.85; }
  &__stack { display: flex; align-items: center; flex-shrink: 0; }
  &__stack-avatar {
    border: 3rpx solid var(--feige-bg);
    color: #fff; font-weight: 700;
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
