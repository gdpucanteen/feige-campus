<template>
  <view class="v2-notify">
    <view v-if="state === 'loading'" class="v2-notify__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-notify__phase v2-notify__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-notify__retry" @tap="load">重试</button>
    </view>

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

      <view v-if="state === 'empty'" class="v2-notify__phase">
        {{ unreadOnly ? '没有未读通知了，可切回查看全部' : '暂无通知' }}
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
          <text v-if="item.body" class="v2-notify__text">{{ item.body }}</text>
        </view>
      </view>

      <view v-if="loadingMore" class="v2-notify__more">正在加载更多…</view>
      <view v-else-if="moreError" class="v2-notify__more v2-notify__more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="hasMore" class="v2-notify__more" @tap="loadMore">加载更多</view>
      <view v-else-if="state === 'success'" class="v2-notify__more v2-notify__more--end">没有更多通知了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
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
import { errorTextOf, formatDateTime, type PagePhase } from '../shared/page-utils'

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
const items = ref<Notification[]>([])
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')
const unreadOnly = ref(false)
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

function listQuery(): { limit: number; unreadOnly?: boolean } {
  return unreadOnly.value ? { limit: PAGE_SIZE, unreadOnly: true } : { limit: PAGE_SIZE }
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
      errorText.value = errorTextOf(cause, '通知加载失败')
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
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase {
    padding: 120rpx 0; text-align: center; color: #666; font-size: 26rpx;
    display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; }
  }
  &__body { display: flex; flex-direction: column; gap: 20rpx; }
  &__toolbar {
    display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  }
  &__toolbar-actions { display: flex; align-items: center; gap: 12rpx; }
  &__toggle--busy { opacity: 0.6; }
  &__unread { font-size: 24rpx; color: #8f959e; }
  &__toggle {
    padding: 10rpx 24rpx; border-radius: 28rpx; font-size: 24rpx;
    border: 2rpx solid #e5e6eb; color: #4e5969; background: #fff;
    &--on { border-color: #4f46e5; color: #4f46e5; background: #eef0ff; }
  }
  &__list { display: flex; flex-direction: column; gap: 16rpx; }
  &__item {
    background: #fff; border-radius: 16rpx; padding: 26rpx 30rpx;
    display: flex; flex-direction: column; gap: 12rpx;
    &--unread { border-left: 6rpx solid #4f46e5; }
  }
  &__row { display: flex; align-items: center; gap: 12rpx; }
  &__dot {
    width: 14rpx; height: 14rpx; border-radius: 50%; background: #e5e6eb; flex-shrink: 0;
    &--unread { background: #d03050; }
  }
  &__category {
    font-size: 22rpx; color: #4f46e5; background: #eef0ff;
    padding: 2rpx 14rpx; border-radius: 14rpx;
  }
  &__time { margin-left: auto; font-size: 22rpx; color: #c9cdd4; }
  &__title { font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__text { font-size: 26rpx; color: #8f959e; line-height: 1.5; }
  &__more { padding: 24rpx 0; text-align: center; color: #8f959e; font-size: 24rpx;
    &--error { color: #d03050; }
    &--end { color: #c9cdd4; }
  }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
