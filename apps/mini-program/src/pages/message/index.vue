<template>
  <view class="message-page">
    <CustomNavBar :title="t('消息')" transparent />

    <!-- 顶部Tab -->
    <view class="message-page__tabs">
      <view
        :class="['message-page__tab', { 'message-page__tab--active': activeTab === 'chat' }]"
        @tap="switchTab('chat')"
      >
        <text>{{ t('私信') }}</text>
        <view v-if="chatUnread > 0" class="message-page__tab-badge">{{ chatUnread > 99 ? '99+' : chatUnread }}</view>
      </view>
      <view
        :class="['message-page__tab', { 'message-page__tab--active': activeTab === 'notify' }]"
        @tap="switchTab('notify')"
      >
        <text>{{ t('通知') }}</text>
        <view v-if="notifyUnread > 0" class="message-page__tab-badge">{{ notifyUnread > 99 ? '99+' : notifyUnread }}</view>
      </view>
    </view>

    <!-- 私信列表 -->
    <view v-if="activeTab === 'chat'" class="message-page__content">
      <view v-for="item in chatList" :key="item.chatterId" class="msg-item" @tap="goChat(item)">
        <image class="msg-item__avatar" :src="ossImage(item.headimgUrl || '', 96, 96)" mode="aspectFill" />
        <view class="msg-item__body">
          <view class="msg-item__top">
            <text class="msg-item__name">{{ item.nickName }}</text>
            <text class="msg-item__time">{{ item.lastTime }}</text>
          </view>
          <text class="msg-item__last">{{ item.lastMessage }}</text>
        </view>
        <view v-if="(item.unread ?? 0) > 0" class="msg-item__badge">{{ item.unread }}</view>
      </view>
      <view v-if="chatList.length === 0 && !chatLoading" class="msg-empty">
        <text style="font-size: 80rpx">💬</text>
        <text class="msg-empty__text">{{ t('暂无私信') }}</text>
      </view>
    </view>

    <!-- 通知列表 -->
    <view v-if="activeTab === 'notify'" class="message-page__content">
      <!-- W1: 操作栏 -->
      <view v-if="notifyList.length > 0" class="message-page__action-bar">
        <text v-if="notifyUnread > 0" class="message-page__read-all" @tap="markAllRead">{{ t('全部已读') }}</text>
        <text v-if="selectedIds.size > 0" class="message-page__delete-selected" @tap="batchDeleteNotify">{{ t('删除') }}({{ selectedIds.size }})</text>
        <text v-else-if="notifyList.length > 0" class="message-page__read-all" @tap="toggleSelectMode">{{ selectMode ? t('取消') : t('管理') }}</text>
      </view>
      <view
        v-for="item in notifyList"
        :key="item.id"
        :class="['msg-item', { 'msg-item--unread': item.state === 0, 'msg-item--selected': selectedIds.has(item.id) }]"
        @tap="selectMode ? toggleSelect(item.id) : handleTapNotify(item)"
        @longpress="enterSelectMode(item.id)"
      >
        <view v-if="selectMode" class="msg-item__checkbox" :class="{ 'msg-item__checkbox--checked': selectedIds.has(item.id) }">
          <text v-if="selectedIds.has(item.id)">✓</text>
        </view>
        <view class="msg-item__icon">
          <text style="font-size: 36rpx">{{ getNotifyIcon(item.type) }}</text>
        </view>
        <view class="msg-item__body">
          <view class="msg-item__top">
            <text class="msg-item__name">{{ getNotifyText(item.type) }}</text>
            <text class="msg-item__time">{{ formatTime(item.createTime) }}</text>
          </view>
        </view>
        <view v-if="item.state === 0" class="msg-item__dot" />
      </view>
      <view v-if="notifyList.length === 0 && !notifyLoading" class="msg-empty">
        <text style="font-size: 80rpx">🔔</text>
        <text class="msg-empty__text">{{ t('暂无通知') }}</text>
      </view>
      <view v-if="notifyHasMore" class="message-page__load-more" @tap="loadMoreNotify">
        <text>{{ t('加载更多') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { ref, onUnmounted } from 'vue'
import Taro, { useDidShow, useDidHide, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { chatApi, remindApi, commonApi } from '@/services/api'
import { resolveRemindRoute } from '@/utils/remind-route'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

type TabType = 'chat' | 'notify'
const activeTab = ref<TabType>('chat')

// === 私信数据 ===
interface ChatListItem {
  /** BUG-10: 后端 Chat 实体字段为 chatterId（双 t） */
  chatterId: string
  userId?: string
  nickName?: string
  headimgUrl?: string
  lastMessage?: string
  lastTime?: string
  unread?: number
  orderId?: string
  isOpen?: number
}
const chatList = ref<ChatListItem[]>([])
const chatLoading = ref(false)
const chatUnread = ref(0)

// === 通知数据 ===
interface NotifyItem {
  id: string
  type: number
  state: number
  fromUserId?: string
  relateId?: string
  createTime?: string
}
const notifyList = ref<NotifyItem[]>([])
const notifyLoading = ref(false)
const notifyUnread = ref(0)
const notifyHasMore = ref(true)
const notifyPage = ref(1)

// W1: 选择模式
const selectMode = ref(false)
const selectedIds = ref<Set<string>>(new Set())
const toggleSelectMode = () => {
  selectMode.value = !selectMode.value
  if (!selectMode.value) selectedIds.value.clear()
}
const enterSelectMode = (id: string) => {
  selectMode.value = true
  selectedIds.value.add(id)
}
const toggleSelect = (id: string) => {
  if (selectedIds.value.has(id)) selectedIds.value.delete(id)
  else selectedIds.value.add(id)
}
const batchDeleteNotify = () => {
  Taro.showModal({
    title: t('提示'), content: t('确定删除选中的通知吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          for (const id of selectedIds.value) {
            await remindApi.delete(id)
          }
          selectedIds.value.clear()
          selectMode.value = false
          Taro.showToast({ title: t('已删除'), icon: 'success' })
          loadNotifyList(1)
        } catch {
          Taro.showToast({ title: t('删除失败'), icon: 'none' })
        }
      }
    }
  })
}

const loadChatList = async () => {
  chatLoading.value = true
  try {
    const res = await chatApi.list()
    chatList.value = Array.isArray(res) ? (res as ChatListItem[]) : ((res as { list?: ChatListItem[] })?.list || [])
    chatUnread.value = chatList.value.reduce((sum, item) => sum + (item.unread ?? 0), 0)
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    chatLoading.value = false
  }
}

const loadNotifyList = async (pageNum = 1) => {
  notifyLoading.value = true
  try {
    const res = await remindApi.page(pageNum, 20) as unknown as { list: NotifyItem[]; hasMore: boolean }
    const list = res.list || []
    notifyList.value = pageNum === 1 ? list : [...notifyList.value, ...list]
    notifyHasMore.value = res.hasMore
    notifyPage.value = pageNum
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    notifyLoading.value = false
  }
}

const loadUnreadCount = async () => {
  try {
    const counts = await commonApi.unreadCount()
    notifyUnread.value = counts.remind ?? 0
    chatUnread.value = counts.chat ?? 0
  } catch {
    // Keep the page usable when the aggregate endpoint is temporarily unavailable.
    try { notifyUnread.value = await remindApi.unread() } catch { /* ignore */ }
  }
}

useDidShow(() => {
loadChatList()
loadNotifyList(1)
loadUnreadCount()
// P1修复: 启动实时未读数轮询（每30秒）——仅在页面可见时运行
if (unreadTimer) clearInterval(unreadTimer)
unreadTimer = setInterval(loadUnreadCount, 30000)
})

// P1修复: 页面隐藏时停止轮询，避免后台无效请求
useDidHide(() => {
if (unreadTimer) { clearInterval(unreadTimer); unreadTimer = null }
})

// BUG-19修复: 本页 enablePullDownRefresh: true（页面配置 + app.config.ts 全局），
// 此前无 usePullDownRefresh 处理器，刷新动画转圈直到离开页面
usePullDownRefresh(() => {
  Promise.all([
    loadChatList().catch(() => { /* ignore */ }),
    loadNotifyList(1).catch(() => { /* ignore */ }),
    loadUnreadCount().catch(() => { /* ignore */ }),
  ]).finally(() => Taro.stopPullDownRefresh())
})

// 实时未读数轮询
let unreadTimer: ReturnType<typeof setInterval> | null = null

onUnmounted(() => {
  if (unreadTimer) { clearInterval(unreadTimer); unreadTimer = null }
})

const switchTab = (tab: TabType) => { activeTab.value = tab }

const goChat = (item: ChatListItem) => {
  const userId = item.userId || item.chatterId
  if (!userId) return
  if (item.isOpen === 0) {
    Taro.showToast({ title: t('该私信通道已关闭'), icon: 'none' })
    return
  }
  const params: string[] = [
    `userId=${userId}`,
    `nickName=${encodeURIComponent(item.nickName || '')}`,
    `headimgUrl=${encodeURIComponent(item.headimgUrl || '')}`,
  ]
  if (item.orderId) params.push(`orderId=${item.orderId}`)
  Taro.navigateTo({ url: `/pages/chat/index?${params.join('&')}` })
}

// === 通知相关 ===
const getNotifyIcon = (type: number): string => {
  // 与后端 NotificationConsumer.persistAndPush 的 remindType 一致
  const icons: Record<number, string> = { 1: '💬', 2: '👍', 3: '💬', 4: '➕', 5: '🛵', 6: '💰', 7: '📣', 8: '🛵' }
  return icons[type] || '🔔'
}

const getNotifyText = (type: number): string => {
  // 修复文案错位：真实映射 1私信/2点赞/3评论/4关注/5订单/6支付/7系统+@提及/8跑腿
  const texts: Record<number, string> = {
    1: t('给你发了私信'), 2: t('赞了你的内容'), 3: t('评论/回复了你'),
    4: t('关注了你'), 5: t('订单状态更新'), 6: t('支付结果通知'),
    7: t('@了你或系统通知'), 8: t('跑腿订单更新'),
  }
  return texts[type] || t('新通知')
}

const formatTime = (time?: string): string => {
  if (!time) return ''
  try {
    const date = new Date(time)
    const diff = Date.now() - date.getTime()
    if (diff < 60000) return t('刚刚')
    if (diff < 3600000) return `${Math.floor(diff / 60000)}${t('分钟前')}`
    if (diff < 86400000) return `${Math.floor(diff / 3600000)}${t('小时前')}`
    return time.substring(0, 10)
  } catch { return time }
}

const handleTapNotify = async (item: NotifyItem) => {
  if (item.state === 0) {
    try {
      await remindApi.markRead(item.id)
      item.state = 1
      notifyUnread.value = Math.max(0, notifyUnread.value - 1)
    } catch { /* ignore */ }
  }
  // P0-4: 跳转映射与 pages/notification 统一走 utils/remind-route
  // （修复: 原实现 type2 赞→用户主页、type3 评论→聊天列表，均为错映射）
  const target = resolveRemindRoute({ type: item.type, relateId: item.relateId, fromUserId: item.fromUserId })
  if (target) Taro.navigateTo({ url: target })
}

const loadMoreNotify = () => {
  if (notifyHasMore.value && !notifyLoading.value) loadNotifyList(notifyPage.value + 1)
}

const markAllRead = async () => {
  try {
    await remindApi.markAllRead()
    notifyList.value.forEach(r => { r.state = 1 })
    notifyUnread.value = 0
    Taro.showToast({ title: t('已全部标记已读'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}
</script>

<style lang="scss">
.message-page { min-height: 100vh; background: var(--bg-primary); }
.message-page__tabs { display: flex; background: #fff; border-bottom: 1rpx solid var(--border-light); }
.message-page__tab { flex: 1; display: flex; align-items: center; justify-content: center; padding: 24rpx 0; font-size: 30rpx; color: var(--text-tertiary); position: relative; gap: 8rpx; }
.message-page__tab--active { color: var(--accent); font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 60rpx; height: 4rpx; background: var(--accent); border-radius: 2rpx; } }
.message-page__tab-badge { background: var(--danger); color: #fff; font-size: 20rpx; min-width: 32rpx; height: 32rpx; border-radius: 16rpx; display: flex; align-items: center; justify-content: center; padding: 0 8rpx; }
.message-page__content { padding: 16rpx; }
.message-page__action-bar { display: flex; justify-content: flex-end; padding: 0 8rpx 16rpx; }
.message-page__read-all { font-size: 24rpx; color: var(--accent); }
.message-page__load-more { text-align: center; padding: 24rpx; font-size: 24rpx; color: var(--accent); }
.msg-item { display: flex; align-items: center; background: #fff; border-radius: 12rpx; padding: 24rpx; margin-bottom: 12rpx; position: relative; }
.msg-item--unread { background: #f8f8ff; border-left: 6rpx solid var(--accent); }
.msg-item__avatar { width: 80rpx; height: 80rpx; border-radius: 50%; background: var(--border-light); flex-shrink: 0; }
.msg-item__icon { width: 80rpx; height: 80rpx; border-radius: 50%; background: var(--bg-primary); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.msg-item__body { flex: 1; margin-left: 16rpx; }
.msg-item__top { display: flex; justify-content: space-between; }
.msg-item__name { font-size: 28rpx; font-weight: 600; }
.msg-item__time { font-size: 22rpx; color: var(--text-disabled); }
.msg-item__last { display: block; font-size: 24rpx; color: var(--text-tertiary); margin-top: 4rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.msg-item__badge { position: absolute; top: 16rpx; right: 16rpx; background: var(--danger); color: #fff; font-size: 20rpx; min-width: 32rpx; height: 32rpx; border-radius: 16rpx; display: flex; align-items: center; justify-content: center; padding: 0 8rpx; }
.msg-item__dot { width: 16rpx; height: 16rpx; border-radius: 50%; background: var(--danger); }
.msg-empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
.msg-empty__text { font-size: 28rpx; color: var(--text-tertiary); margin-top: 16rpx; }

@media (prefers-color-scheme: dark) {
  .message-page { background: #121212; }
  .message-page__tabs { background: #1e1e1e; border-bottom-color: #333; }
  .message-page__tab { color: #666; }
  .message-page__read-all { color: #818cf8; }
  .msg-item { background: #1e1e1e; }
  .msg-item--unread { background: #1a1a2e; }
  .msg-item__icon { background: #2a2a2a; }
  .msg-item__name { color: #f5f5f5; }
  .msg-item__last { color: #888; }
  .msg-empty__text { color: #888; }
}
</style>
