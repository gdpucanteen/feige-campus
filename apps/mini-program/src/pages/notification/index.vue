<template>
  <view class="notification-page">
    <CustomNavBar :title="t('通知中心')" show-back />

    <!-- 分类Tab -->
    <view class="notification-page__tabs">
      <text
        v-for="tab in tabs"
        :key="tab.value"
        :class="['notification-page__tab', { 'notification-page__tab--active': activeTab === tab.value }]"
        @tap="switchTab(tab.value)"
      >{{ tab.label }}</text>
      <text v-if="unreadCount > 0" class="notification-page__unread-badge">{{ unreadCount > 99 ? '99+' : unreadCount }}</text>
    </view>

    <!-- 全部已读按钮 -->
    <view v-if="displayList.length > 0 && unreadCount > 0" class="notification-page__action-bar">
      <text class="notification-page__read-all" @tap="markAllRead">{{ t('全部已读') }}</text>
    </view>

    <!-- 骨架屏 -->
    <view v-if="loading" class="notification-page__skeleton">
      <Skeleton :loading="true" type="user-list" :count="6" />
    </view>

    <!-- P1-15: 错误态（加载失败，可重试） -->
    <ErrorState v-else-if="loadError" :text="t('通知加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />

    <!-- 通知列表 -->
    <scroll-view v-else-if="displayList.length > 0" scroll-y class="notification-page__scroll" @scrolltolower="loadMore">
      <view
        v-for="item in displayList"
        :key="item.id"
        :class="['notification-page__item', { 'notification-page__item--unread': item.state === 0 }]"
        @tap="handleTapItem(item)"
      >
        <view class="notification-page__item-icon">
          <text style="font-size: 36rpx">{{ getTypeIcon(item.type) }}</text>
        </view>
        <view class="notification-page__item-body">
          <text class="notification-page__item-text">{{ getTypeText(item.type) }}</text>
          <text class="notification-page__item-time">{{ formatTime(item.createTime) }}</text>
        </view>
        <view v-if="item.state === 0" class="notification-page__item-dot" />
      </view>
      <view v-if="hasMore" class="notification-page__loading"><text>{{ t('加载中...') }}</text></view>
      <view v-else class="notification-page__end"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>

    <!-- 空状态 -->
    <EmptyState v-else type="notification" :text="t('暂无通知')" hint="有新的点赞、评论或关注时会在这里提醒你" />
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
import { remindApi } from '@/services/api'
import { resolveRemindRoute } from '@/utils/remind-route'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

interface RemindItem {
  id: string
  userId?: string
  type: number
  state: number
  fromUserId?: string
  relateId?: string
  readTime?: string
  createTime?: string
}

const loading = ref(true)
// P1-15: 首屏加载失败态（内联 ErrorState + 重试，替代纯 toast）
const loadError = ref(false)
const reminds = ref<RemindItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const unreadCount = ref(0)
// -1 = 全部；其余为后端 Remind.type 真实值（1私信/2点赞/3评论/4关注/5订单/6支付/7系统+@提及/8跑腿）
const activeTab = ref(-1)

const tabs = [
  { label: t('全部'), value: -1 },
  { label: t('点赞'), value: 2 },
  { label: t('评论'), value: 3 },
  { label: t('关注'), value: 4 },
  { label: t('@我'), value: 7 },
]

// P1-4: Tab 切换走服务端过滤
const displayList = computed(() => reminds.value)

const getTypeIcon = (type: number): string => {
  const icons: Record<number, string> = { 1: '💬', 2: '👍', 3: '💬', 4: '➕', 5: '🛵', 6: '💰', 7: '📣', 8: '🛵' }
  return icons[type] || '🔔'
}

const getTypeText = (type: number): string => {
  // 与后端 NotificationConsumer.persistAndPush 的 remindType 一一对应
  const texts: Record<number, string> = {
    1: t('给你发了私信'),
    2: t('赞了你的内容'),
    3: t('评论/回复了你'),
    4: t('关注了你'),
    5: t('你的订单有更新'),
    6: t('支付结果通知'),
    7: t('@了你或收到系统通知'),
    8: t('你的跑腿订单有更新'),
  }
  return texts[type] || t('收到一条新通知')
}

const formatTime = (time?: string): string => {
  if (!time) return ''
  try {
    const date = new Date(time)
    const now = Date.now()
    const diff = now - date.getTime()
    if (diff < 60000) return t('刚刚')
    if (diff < 3600000) return `${Math.floor(diff / 60000)}${t('分钟前')}`
    if (diff < 86400000) return `${Math.floor(diff / 3600000)}${t('小时前')}`
    if (diff < 604800000) return `${Math.floor(diff / 86400000)}${t('天前')}`
    return time.substring(0, 10)
  } catch { return time }
}

// BUG-25修复: 请求序号守卫 — 快速切换 tab 时旧请求返回会覆盖新 tab 数据
let loadRequestId = 0

const loadData = async (pageNum = 1) => {
  const currentRequestId = ++loadRequestId
  if (pageNum === 1) { loading.value = true; loadError.value = false }
  try {
    // P1-4: 按类型走服务端过滤接口，全部Tab用分页接口
    const res = (activeTab.value === -1
      ? await remindApi.page(pageNum, 20)
      : await remindApi.pageByType(activeTab.value, pageNum, 20)) as unknown as { list: RemindItem[]; hasMore: boolean }
    if (currentRequestId !== loadRequestId) return // 已切换到其他 tab，丢弃过期结果
    const list = res.list || []
    reminds.value = pageNum === 1 ? list : [...reminds.value, ...list]
    hasMore.value = res.hasMore
    page.value = pageNum
    if (pageNum === 1) {
      try { unreadCount.value = await remindApi.unread() } catch { /* ignore */ }
    }
  } catch {
    if (currentRequestId === loadRequestId) {
      // P1-15: 首屏失败 → 内联错误态；加载更多失败 → toast
      if (pageNum === 1) loadError.value = true
      else Taro.showToast({ title: t('加载失败'), icon: 'none' })
    }
  } finally {
    if (currentRequestId === loadRequestId) loading.value = false
    Taro.stopPullDownRefresh()
  }
}

// P1-15: 错误态重试
const handleRetry = () => { loadData(1) }

useLoad(() => { loadData(1) })
usePullDownRefresh(() => { loadData(1) })

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

const switchTab = (_tab: number) => {
  if (activeTab.value === _tab) return
  activeTab.value = _tab
  page.value = 1
  hasMore.value = true
  reminds.value = []
  loadData(1)
}

const handleTapItem = async (item: RemindItem) => {
  if (item.state === 0) {
    try {
      await remindApi.markRead(item.id)
      item.state = 1
      unreadCount.value = Math.max(0, unreadCount.value - 1)
    } catch { /* ignore */ }
  }
  // P0-4: 跳转映射与 pages/message 统一走 utils/remind-route
  const target = resolveRemindRoute({ type: item.type, relateId: item.relateId, fromUserId: item.fromUserId })
  if (target) Taro.navigateTo({ url: target })
}

const markAllRead = async () => {
  try {
    // BUG-25修复: 此前用 Promise.all 逐条标记"当前已加载"的未读项后把角标清零，
    // 未加载页的未读实际未读；改调专用端点 remindApi.markAllRead()（POST /v1/remind/read-all）
    await remindApi.markAllRead()
    reminds.value.forEach(r => { r.state = 1 })
    unreadCount.value = 0
    Taro.showToast({ title: t('已全部标记已读'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.notification-page {
  min-height: 100vh; background: var(--bg-primary);
  &__tabs { display: flex; padding: 16rpx 24rpx; gap: 24rpx; background: var(--bg-card); position: relative; border-bottom: 1rpx solid var(--border-light); }
  &__tab { font-size: 28rpx; color: var(--text-tertiary); padding: 8rpx 0; position: relative; }
  &__tab--active { color: var(--accent); font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 40rpx; height: 4rpx; background: var(--accent); border-radius: 2rpx; } }
  &__unread-badge { position: absolute; right: 24rpx; top: 50%; transform: translateY(-50%); background: var(--danger); color: var(--accent-contrast); font-size: 20rpx; min-width: 32rpx; height: 32rpx; border-radius: 16rpx; display: flex; align-items: center; justify-content: center; padding: 0 8rpx; }
  &__action-bar { display: flex; justify-content: flex-end; padding: 12rpx 24rpx; background: var(--bg-card); }
  &__read-all { font-size: 24rpx; color: var(--accent); }
  &__scroll { height: calc(100vh - 200rpx); }
  &__skeleton { padding: 16rpx; }
  &__item { display: flex; align-items: center; background: var(--bg-card); padding: 24rpx; margin: 0 16rpx 12rpx; border-radius: var(--radius-md); position: relative; }
  &__item--unread { background: var(--accent-bg); border-left: 6rpx solid var(--accent); }
  &__item-icon { width: 72rpx; height: 72rpx; border-radius: 50%; background: var(--bg-hover); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
  &__item-body { flex: 1; margin-left: 16rpx; display: flex; flex-direction: column; gap: 4rpx; }
  &__item-text { font-size: 28rpx; color: var(--text-primary); }
  &__item-time { font-size: 22rpx; color: var(--text-disabled); }
  &__item-dot { width: 16rpx; height: 16rpx; border-radius: 50%; background: var(--danger); }
  &__loading, &__end { text-align: center; padding: 24rpx; font-size: 24rpx; color: var(--text-disabled); }
}
</style>
