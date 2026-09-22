<template>
  <view class="message-page">
    <CustomNavBar :title="t('消息')" />

    <!-- 顶部Tab: 复用 app.scss 的 .seg 分段控件（--seg-part 给出单项占比） -->
    <view class="message-page__tabs">
      <view class="seg" style="--seg-part: 0.5">
        <view class="seg__thumb" :style="segThumbStyle" />
        <view
          :class="['seg__item', { 'seg__item--on': activeTab === 'chat' }]"
          :hover-class="activeTab === 'chat' ? 'none' : 'h-pill'" :hover-stay-time="80"
          @tap="switchTab('chat')"
        >
          <text>{{ t('私信') }}</text>
          <view v-if="chatUnread > 0" class="badge-count">{{ chatUnread > 99 ? '99+' : chatUnread }}</view>
        </view>
        <view
          :class="['seg__item', { 'seg__item--on': activeTab === 'notify' }]"
          :hover-class="activeTab === 'notify' ? 'none' : 'h-pill'" :hover-stay-time="80"
          @tap="switchTab('notify')"
        >
          <text>{{ t('通知') }}</text>
          <view v-if="notifyUnread > 0" class="badge-count">{{ notifyUnread > 99 ? '99+' : notifyUnread }}</view>
        </view>
      </view>
    </view>

    <!-- 私信列表 -->
    <view v-if="activeTab === 'chat'" class="message-page__content">
      <view
        v-for="item in chatList" :key="item.chatterId"
        class="msg-item t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="100"
        @tap="goChat(item)"
      >
        <image class="msg-item__avatar" :src="ossImage(item.headimgUrl || '', 96, 96)" mode="aspectFill" />
        <view class="msg-item__body">
          <view class="msg-item__top">
            <text class="msg-item__name">{{ item.nickName }}</text>
            <text class="msg-item__time">{{ item.lastTime }}</text>
          </view>
          <text class="msg-item__last">{{ item.lastMessage }}</text>
        </view>
        <view v-if="(item.unread ?? 0) > 0" class="msg-item__badge badge-count">{{ item.unread }}</view>
      </view>
      <EmptyState v-if="chatList.length === 0 && !chatLoading" type="message" :text="t('暂无私信')" />
    </view>

    <!-- 通知列表 -->
    <view v-if="activeTab === 'notify'" class="message-page__content">
      <!-- W1: 操作栏 -->
      <view v-if="notifyList.length > 0" class="message-page__action-bar">
        <text v-if="notifyUnread > 0" class="message-page__read-all t-press" hover-class="h-pill" :hover-stay-time="80" @tap="markAllRead">{{ t('全部已读') }}</text>
        <text v-if="selectedIds.size > 0" class="message-page__delete-selected t-press" hover-class="h-pill" :hover-stay-time="80" @tap="batchDeleteNotify">{{ t('删除') }}({{ selectedIds.size }})</text>
        <text v-else-if="notifyList.length > 0" class="message-page__read-all t-press" hover-class="h-pill" :hover-stay-time="80" @tap="toggleSelectMode">{{ selectMode ? t('取消') : t('管理') }}</text>
      </view>
      <view
        v-for="item in notifyList"
        :key="item.id"
        :class="['msg-item', 't-press', { 'msg-item--unread': item.state === 0, 'msg-item--selected': selectedIds.has(item.id) }]"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="100"
        @tap="selectMode ? toggleSelect(item.id) : handleTapNotify(item)"
        @longpress="enterSelectMode(item.id)"
      >
        <view v-if="selectMode" class="msg-item__checkbox" :class="{ 'msg-item__checkbox--checked': selectedIds.has(item.id) }">
          <view class="fi fi--xs fi-check" />
        </view>
        <view class="msg-item__icon">
          <view :class="['fi', 'fi--md', notifyIconClass(item.type)]" />
        </view>
        <view class="msg-item__body">
          <view class="msg-item__top">
            <text class="msg-item__name">{{ getNotifyText(item.type) }}</text>
            <text class="msg-item__time">{{ formatTime(item.createTime) }}</text>
          </view>
        </view>
        <view v-if="item.state === 0" class="msg-item__dot" />
      </view>
      <EmptyState v-if="notifyList.length === 0 && !notifyLoading" type="notification" :text="t('暂无通知')" />
      <view v-if="notifyHasMore" class="message-page__load-more t-press" hover-class="h-pill" :hover-stay-time="80" @tap="loadMoreNotify">
        <text>{{ t('加载更多') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { ref, computed, onUnmounted } from 'vue'
import Taro, { useDidShow, useDidHide, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import EmptyState from '@/components/EmptyState.vue'
import { chatApi, remindApi, commonApi } from '@/services/api'
import { resolveRemindRoute } from '@/utils/remind-route'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

type TabType = 'chat' | 'notify'
const activeTab = ref<TabType>('chat')
const segThumbStyle = computed(() => `transform: translateX(${activeTab.value === 'chat' ? 0 : 100}%)`)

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
const notifyIconClass = (type: number): string => {
  // 与后端 NotificationConsumer.persistAndPush 的 remindType 一致
  const icons: Record<number, string> = {
    1: 'fi-comment', 2: 'fi-heart', 3: 'fi-comment', 4: 'fi-users',
    5: 'fi-bolt', 6: 'fi-wallet', 7: 'fi-bell', 8: 'fi-bolt',
  }
  return icons[type] || 'fi-bell'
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
    // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
    const date = new Date(time.replace(' ', 'T'))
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
/* 只写一份亮色即可: 暗色由 app.scss 的 .theme-dark / prefers-color-scheme 双通道
   切换同名令牌。原先这里另有一整块 @media (prefers-color-scheme: dark) 硬编码
   #121212/#1e1e1e —— 与令牌层的暗色值互相打架，现全部删除。 */
.message-page {
  min-height: 100vh;
  padding-bottom: calc(var(--safe-bottom) + 32rpx);
  background: var(--bg-primary);
}
.message-page__tabs { padding: 12rpx var(--space-gutter) 4rpx; }
.message-page__content {
  padding: 16rpx var(--space-gutter) 0;
  animation: riseIn var(--dur-enter) var(--ease-out-quint) both;
}
.message-page__action-bar { display: flex; justify-content: flex-end; gap: 28rpx; padding: 0 10rpx 16rpx; }
.message-page__read-all,
.message-page__delete-selected { font-size: var(--font-sm); font-weight: 500; padding: 8rpx 12rpx; border-radius: var(--radius-sm); }
.message-page__read-all { color: var(--accent); }
.message-page__delete-selected { color: var(--danger); }
.message-page__load-more {
  display: flex; justify-content: center; padding: 28rpx;
  font-size: var(--font-sm); color: var(--accent);
}

/* 列表行 */
.msg-item {
  position: relative;
  display: flex; align-items: center;
  padding: 24rpx; margin-bottom: 12rpx;
  background: var(--bg-card);
  border: var(--hairline) solid var(--border-light);
  border-radius: var(--radius-xl);
  box-shadow: var(--shadow-sm);
}
/* 未读靠「姓名加重 + 红点 + 计数徽标」表达，不再用左侧色条（色条会挤动行宽，
   且读起来像"选中"而不是"未读"） */
.msg-item--unread .msg-item__name { font-weight: 700; }
.msg-item--selected { border-color: var(--accent); box-shadow: 0 0 0 2rpx var(--accent-bg); }

.msg-item__avatar {
  width: 88rpx; height: 88rpx; border-radius: 50%; flex-shrink: 0;
  background: var(--bg-fill);
  box-shadow: 0 0 0 1rpx var(--border-light);
}
.msg-item__icon {
  width: 88rpx; height: 88rpx; border-radius: 28rpx; flex-shrink: 0;
  display: flex; align-items: center; justify-content: center;
  background: var(--bg-fill); color: var(--text-secondary);
}
.msg-item__body { flex: 1; min-width: 0; margin-left: 20rpx; }
.msg-item__top { display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx; }
.msg-item__name {
  font-size: var(--font-md); font-weight: 600; color: var(--text-primary);
  letter-spacing: -0.3rpx;
  overflow: hidden; white-space: nowrap; text-overflow: ellipsis;
}
.msg-item__time {
  flex-shrink: 0; font-size: var(--font-2xs); color: var(--text-disabled);
  font-variant-numeric: tabular-nums;
}
.msg-item__last {
  display: block; font-size: var(--font-sm); color: var(--text-tertiary);
  margin-top: 8rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.msg-item__badge { position: absolute; top: 20rpx; right: 20rpx; }
.msg-item__dot {
  width: 14rpx; height: 14rpx; border-radius: 50%; flex-shrink: 0;
  margin-left: 16rpx; background: var(--danger);
}
.msg-item__checkbox {
  width: 40rpx; height: 40rpx; border-radius: 50%; flex-shrink: 0;
  margin-right: 16rpx;
  display: flex; align-items: center; justify-content: center;
  border: 2rpx solid var(--border-dark); color: transparent;
  transition: background-color var(--dur-fast) var(--ease-default),
              border-color var(--dur-fast) var(--ease-default),
              color var(--dur-fast) var(--ease-default);
}
.msg-item__checkbox--checked {
  background: var(--accent); border-color: var(--accent); color: var(--accent-contrast);
}
</style>
