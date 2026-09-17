<template>
  <view class="chat-page">
    <CustomNavBar :title="chaterInfo.nickName || t('聊天')" show-back />

    <!-- T5.6: 实时连接状态提示 -->
    <view v-if="wsState !== 'connected'" class="chat-page__ws-status">
      <text>{{ wsState === 'connecting' ? t('连接中...') : t('正在重连...') }}</text>
    </view>

    <!-- 订单跳转条（跑腿订单聊天） -->
    <view v-if="orderId" class="chat-page__order-bar" @tap="goOrderDetail">
      <text>📋 {{ t('点击查看订单详情') }}</text>
      <text class="chat-page__order-arrow">›</text>
    </view>

    <!-- 消息列表 -->
    <scroll-view
      class="chat-page__messages"
      scroll-y
      :scroll-top="scrollTop"
      :refresher-triggered="isRefreshing"
      refresher-enabled
      :style="{ height: scrollHeight + 'px' }"
      @refresherrefresh="loadMoreHistory"
    >
      <!-- 全部历史消息提示 -->
      <view v-if="noMoreHistory" class="chat-page__divider">
        <text>— {{ t('全部历史消息已加载') }} —</text>
      </view>

      <!-- 消息气泡 -->
      <view
        v-for="(msg, index) in messageList"
        :key="msg.id || index"
        class="msg-row"
      >
        <!-- 时间分隔 -->
        <view v-if="shouldShowTime(index)" class="msg-time">
          {{ formatTime(msg.createTime) }}
        </view>

        <!-- 左边消息（对方） -->
        <view v-if="msg.senderId !== currentUserId" class="msg-bubble msg-bubble--left">
          <image
            v-if="chaterInfo.headimgUrl"
            class="msg-bubble__avatar"
            :src="chaterInfo.headimgUrl"
            mode="aspectFill"
          />
          <view v-else class="msg-bubble__avatar msg-bubble__avatar--placeholder">
            <text>{{ (chaterInfo.nickName || 'U')[0] }}</text>
          </view>
          <view class="msg-bubble__content msg-bubble__content--left">
            {{ msg.messageContent }}
          </view>
        </view>

        <!-- 右边消息（自己） -->
        <view v-else class="msg-bubble msg-bubble--right">
          <!-- AF1: 撤回提示 -->
          <view v-if="msg._recalled" class="msg-bubble__recalled">
            <text>{{ t('你撤回了一条消息') }}</text>
          </view>
          <template v-else>
            <view class="msg-bubble__content msg-bubble__content--right" @longpress="handleLongPress(msg)">
              <!-- AF1: 引用消息 -->
              <view v-if="msg.replyTo" class="msg-bubble__quote">
                <text class="msg-bubble__quote-text">{{ msg.replyTo }}</text>
              </view>
              {{ msg.messageContent }}
            </view>
            <image
              v-if="currentUserAvatar"
              class="msg-bubble__avatar"
              :src="currentUserAvatar"
              mode="aspectFill"
            />
            <view v-else class="msg-bubble__avatar msg-bubble__avatar--placeholder msg-bubble__avatar--self">
              <text>{{ (currentUserName || 'I')[0] }}</text>
            </view>
          </template>
        </view>
      </view>

      <!-- 加载状态 -->
      <view v-if="loadingHistory" class="chat-page__loading">
        <text>{{ t('加载中...') }}</text>
      </view>
    </scroll-view>

    <!-- 输入栏 -->
    <view class="chat-page__input-bar">
      <text class="chat-page__emoji-btn" @tap="showEmojiPanel = !showEmojiPanel">😊</text>
      <input
        v-model="inputText"
        class="chat-page__input"
        :placeholder="t('请输入消息')"
        confirm-type="send"
        :adjust-position="true"
        @confirm="sendMessage"
        @focus="showEmojiPanel = false"
      />
      <button
        class="chat-page__send-btn"
        :disabled="!inputText.trim() || sending"
        @tap="sendMessage"
      >{{ t('发送') }}</button>
    </view>

    <!-- R1: 表情面板 -->
    <view v-if="showEmojiPanel" class="chat-page__emoji-panel">
      <text
        v-for="emoji in emojiList"
        :key="emoji"
        class="chat-page__emoji-item"
        @tap="insertEmoji(emoji)"
      >{{ emoji }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed, nextTick } from 'vue'
import Taro, { useLoad, useDidShow, useDidHide } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { chatApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useChatWebSocket, type WsMessage } from '@/composables/useChatWebSocket'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface ChatMessage {
  id?: string
  senderId: string
  messageContent: string
  createTime: string
}

const auth = useAuthStore()

// T5.6: IM 实时通道 — WebSocket 接收新消息
const onWsMessage = (msg: WsMessage) => {
  // 审计P0-4①修复: 适配后端真实协议——新消息为平铺 {"type":"message",messageId,senderId,
  // content,timestamp}（旧代码监听的 chat_message+data 包络后端从未下发，实时消息被静默丢弃）
  if (msg.type === 'message') {
    if (!msg.senderId || !msg.content) return
    // 只追加当前聊天对象的消息（自己发出的已由 REST 响应渲染，避免双份）
    if (msg.senderId !== chaterInfo.value.userId) return
    // 按 messageId 去重（离线缓冲重放/多端场景）
    if (msg.messageId && messageList.value.some((x) => x.id === msg.messageId)) return
    messageList.value.push({
      id: msg.messageId,
      senderId: msg.senderId,
      messageContent: msg.content,
      createTime: msg.timestamp || new Date().toISOString(),
    })
    nextTick(() => scrollToBottom())
    return
  }
  if (msg.type === 'recall' && msg.messageId) {
    // 对端撤回通知: 本地标记撤回态
    const target = messageList.value.find((x) => x.id === msg.messageId) as (ChatMessage & { _recalled?: boolean }) | undefined
    if (target) target._recalled = true
  }
  // read_receipt/heartbeat/通知类事件由轮询与消息中心覆盖，此处不处理
}

// T5.6: 重连后拉取离线消息
const onWsReconnect = () => {
  loadMessages()
}

const { connectionState: wsState, connect: wsConnect, disconnect: wsDisconnect } = useChatWebSocket(onWsMessage, onWsReconnect)

// D27修复: 安全解码函数，防止畸形URL参数导致崩溃
const safeDecode = (str: string): string => {
  try { return decodeURIComponent(str) } catch { return str }
}

// 聊天对象信息
const chaterInfo = ref({
  userId: '',
  nickName: '',
  headimgUrl: '',
})
const orderId = ref('')

// 消息列表
const messageList = ref<ChatMessage[]>([])
const inputText = ref('')
const sending = ref(false)
const loadingHistory = ref(false)

// R1: 表情面板
const showEmojiPanel = ref(false)
const emojiList = ['😀', '😂', '😍', '🥰', '😎', '🤔', '😅', '😢', '😡', '👍',
  '👎', '❤️', '🔥', '🎉', '🎁', '💪', '🙏', '👌', '✌️', '🤞',
  '👀', '💪', '🌟', '⚡', '💯', '_SLEEP', '🌙', '☀️', '🌈', '🍕',
  '🍔', '☕', '🍺', '⚽', '🏀', '🎵', '📚', '✏️', '💡', '🔔']
const insertEmoji = (emoji: string) => {
  inputText.value += emoji
}

// AF1: 长按消息 — 撤回/引用回复
const handleLongPress = (msg: ChatMessage & { _recalled?: boolean }) => {
  Taro.showActionSheet({
    itemList: [t('撤回'), t('引用回复'), t('复制')],
    success: (res) => {
      if (res.tapIndex === 0) {
        // 撤回（仅自己消息 + 2分钟内）
        handleRecall(msg)
      } else if (res.tapIndex === 1) {
        // 引用回复
        inputText.value = `「${msg.messageContent.substring(0, 30)}」 `
        Taro.showToast({ title: t('已引用'), icon: 'none', duration: 500 })
      } else if (res.tapIndex === 2) {
        Taro.setClipboardData({ data: msg.messageContent })
      }
    }
  })
}

// AF1: 消息撤回
const handleRecall = async (msg: ChatMessage & { _recalled?: boolean }) => {
  // 检查时间限制（2分钟内可撤回）
  const msgTime = new Date(msg.createTime).getTime()
  if (Date.now() - msgTime > 120000) {
    Taro.showToast({ title: t('超过2分钟无法撤回'), icon: 'none' })
    return
  }
  Taro.showModal({
    title: t('提示'), content: t('确定撤回这条消息吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await chatApi.recallMessage(msg.id!)
          msg._recalled = true
          Taro.showToast({ title: t('已撤回'), icon: 'success', duration: 800 })
        } catch {
          Taro.showToast({ title: t('撤回失败'), icon: 'none' })
        }
      }
    }
  })
}

// 分页
const pageNum = ref(1)
const pageSize = ref(20)
const noMoreHistory = ref(false)
const isRefreshing = ref(false)

// 滚动控制
const scrollTop = ref(0)
const scrollHeight = ref(600)

// 当前用户信息
const currentUserId = computed(() => auth.user?.id || '')
const currentUserAvatar = computed(() => auth.user?.avatarUrl || '')
const currentUserName = computed(() => auth.user?.nickname || '')

useLoad((options) => {
  // 解析参数
  chaterInfo.value.userId = options?.userId || ''
  chaterInfo.value.nickName = options?.nickName ? safeDecode(options.nickName) : ''
  chaterInfo.value.headimgUrl = options?.headimgUrl ? safeDecode(options.headimgUrl) : ''
  orderId.value = options?.orderId || ''

  if (!chaterInfo.value.userId) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1000)
    return
  }

  if (chaterInfo.value.userId === currentUserId.value) {
    Taro.showToast({ title: t('不能给自己发消息哦'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1500)
    return
  }

  // 计算可用高度
  const sysInfo = Taro.getSystemInfoSync()
  // 减去 navbar(约88rpx+statusBar) 和 input bar(约130rpx)
  const navbarHeight = (sysInfo.statusBarHeight || 44) + 44
  const inputBarHeight = 65
  scrollHeight.value = sysInfo.windowHeight - navbarHeight - inputBarHeight

  loadMessages()
})

useDidShow(() => {
  // 标记已读
  if (chaterInfo.value.userId) {
    chatApi.markRead(chaterInfo.value.userId).catch(() => { /* 标记已读失败不影响主流程 */ })
  }
  // T5.6: 页面显示时连接 WebSocket
  wsConnect()
})

useDidHide(() => {
  // 离开时标记已读
  if (chaterInfo.value.userId) {
    chatApi.markRead(chaterInfo.value.userId).catch(() => { /* 标记已读失败不影响主流程 */ })
  }
  // T5.6: 页面隐藏时断开 WebSocket
  wsDisconnect()
})

/** 加载消息列表 */
const loadMessages = async (isLoadMore = false) => {
  if (isLoadMore) {
    if (noMoreHistory.value || loadingHistory.value) return
    pageNum.value++
  } else {
    pageNum.value = 1
    noMoreHistory.value = false
  }

  loadingHistory.value = true
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      chaterId: chaterInfo.value.userId,
      page: pageNum.value,
      pageSize: pageSize.value,
    }
    if (orderId.value) params.orderId = orderId.value

    const res = await chatApi.messages(params)
    const records = ((res as { list?: ChatMessage[]; records?: ChatMessage[] })?.list || (res as { records?: ChatMessage[] })?.records || res || []) as ChatMessage[]

    if (records.length < pageSize.value) {
      noMoreHistory.value = true
    }

    if (isLoadMore) {
      // 历史消息插到前面
      messageList.value = [...records, ...messageList.value]
    } else {
      messageList.value = records
      // 滚动到底部
      await nextTick()
      scrollToBottom()
    }
  } catch {
    if (!isLoadMore) {
      Taro.showToast({ title: t('加载失败'), icon: 'none' })
    }
  } finally {
    loadingHistory.value = false
    isRefreshing.value = false
  }
}

/** 下拉加载更多历史消息 */
const loadMoreHistory = () => {
  if (isRefreshing.value) return
  isRefreshing.value = true
  loadMessages(true)
}

/** 发送消息 */
const sendMessage = async () => {
  const text = inputText.value.trim()
  if (!text || sending.value) return

  // 不能给自己发
  if (chaterInfo.value.userId === currentUserId.value) {
    Taro.showToast({ title: t('不能给自己发消息'), icon: 'none' })
    return
  }

  sending.value = true

  // 乐观更新：先在本地添加消息
  // M5修复: 使用唯一tempId代替引用比较
  const optimisticMsg: ChatMessage = {
    id: `temp_${Date.now()}`,
    senderId: currentUserId.value,
    messageContent: text,
    createTime: new Date().toISOString(),
  }
  messageList.value.push(optimisticMsg)
  inputText.value = ''
  await nextTick()
  scrollToBottom()

  try {
    const data: Record<string, unknown> = {
      receiverId: chaterInfo.value.userId,
      messageContent: text,
    }
    if (orderId.value) data.orderId = orderId.value

    await chatApi.send(data)
    // 发送成功后不需要额外操作，乐观更新已经显示了
  } catch {
    // 发送失败，标记最后一条消息为失败
    Taro.showToast({ title: t('发送失败'), icon: 'none' })
    // 回退：移除乐观消息（M5修复: 用ID查找代替引用比较）
    const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
    if (idx >= 0) {
      messageList.value.splice(idx, 1)
      // 恢复输入内容
      inputText.value = text
    }
  } finally {
    sending.value = false
  }
}

/** 滚动到底部 */
const scrollToBottom = () => {
  setTimeout(() => {
    // 使用随机数强制触发 scroll-view 更新
    scrollTop.value = 99999 + Math.random() * 100
  }, 50)
}

/** 判断是否显示时间分隔（5分钟间隔以上才显示） */
const shouldShowTime = (index: number): boolean => {
  if (index === 0) return true
  const prev = messageList.value[index - 1]
  const curr = messageList.value[index]
  const prevTime = new Date(prev.createTime).getTime()
  const currTime = new Date(curr.createTime).getTime()
  return currTime - prevTime > 5 * 60 * 1000
}

/** 格式化时间显示 */
const formatTime = (timeStr: string): string => {
  if (!timeStr) return ''
  const old = new Date(timeStr)
  if (isNaN(old.getTime())) return ''
  const now = new Date()
  const h = old.getHours()
  const m = old.getMinutes()
  const hh = h < 10 ? '0' + h : '' + h
  const mm = m < 10 ? '0' + m : '' + m
  const Y = old.getFullYear()
  const M = old.getMonth() + 1
  const D = old.getDate()
  const nY = now.getFullYear()
  const nM = now.getMonth() + 1
  const nD = now.getDate()

  if (D === nD && M === nM && Y === nY) return `${hh}:${mm}`
  // 昨天：通过日期对象比较，正确处理跨月
  const yesterday = new Date(now)
  yesterday.setDate(yesterday.getDate() - 1)
  if (D === yesterday.getDate() && M === yesterday.getMonth() + 1 && Y === yesterday.getFullYear()) return `${t('昨天')} ${hh}:${mm}`
  if (Y === nY) return `${M}${t('月')}${D}${t('日')} ${hh}:${mm}`
  return `${Y}${t('年')}${M}${t('月')}${D}${t('日')} ${hh}:${mm}`
}

/** 跳转订单详情 */
const goOrderDetail = () => {
  if (!orderId.value) return
  Taro.navigateTo({
    url: `/package_errand/pages/errand-detail/index?id=${orderId.value}`,
  })
}
</script>

<style lang="scss">
.chat-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: #f5f5f5;

  &__order-bar {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8rpx;
    background: #fff;
    padding: 16rpx 24rpx;
    font-size: 26rpx;
    color: #4f46e5;
    border-bottom: 1rpx solid #f0f0f0;
  }

  &__order-arrow {
    font-size: 32rpx;
    color: #4f46e5;
  }

  &__ws-status {
    text-align: center;
    padding: 8rpx 24rpx;
    font-size: 22rpx;
    color: #999;
    background: #fffbe6;
    border-bottom: 1rpx solid #fff1cc;
  }

  &__messages {
    flex: 1;
    padding: 16rpx 0;
  }

  &__divider {
    text-align: center;
    padding: 20rpx 0;
    font-size: 22rpx;
    color: #ccc;
  }

  &__loading {
    text-align: center;
    padding: 16rpx;
    font-size: 22rpx;
    color: #ccc;
  }

  &__input-bar {
    display: flex;
    align-items: center;
    background: #fff;
    padding: 16rpx 20rpx;
    gap: 16rpx;
    box-shadow: 0 -2rpx 12rpx rgba(0, 0, 0, 0.06);
    padding-bottom: calc(16rpx + env(safe-area-inset-bottom));
  }

  &__input {
    flex: 1;
    height: 72rpx;
    background: #f5f5f5;
    border-radius: 12rpx;
    padding: 0 24rpx;
    font-size: 28rpx;
    color: #333;
  }

  &__send-btn {
    flex-shrink: 0;
    height: 72rpx;
    line-height: 72rpx;
    padding: 0 36rpx;
    background: #4f46e5;
    color: #fff;
    font-size: 28rpx;
    border-radius: 12rpx;
    border: none;

    &[disabled] {
      background: #d0d0d0;
      color: #fff;
    }
  }

  &__emoji-btn {
    font-size: 44rpx;
    flex-shrink: 0;
    padding: 0 8rpx;
  }

  &__emoji-panel {
    display: flex;
    flex-wrap: wrap;
    padding: 16rpx 20rpx;
    background: #fff;
    border-top: 1rpx solid #f0f0f0;
    max-height: 400rpx;
    overflow-y: auto;
    padding-bottom: calc(16rpx + env(safe-area-inset-bottom));
  }

  &__emoji-item {
    width: 80rpx;
    height: 80rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 44rpx;
  }
}

/* 消息行 */
.msg-row {
  padding: 0 24rpx;
}

/* 时间分隔 */
.msg-time {
  text-align: center;
  padding: 20rpx 0 12rpx;
  font-size: 22rpx;
  color: #aaa;
}

/* 消息气泡 */
.msg-bubble {
  display: flex;
  align-items: flex-start;
  margin-bottom: 24rpx;

  &--left {
    flex-direction: row;
  }

  &--right {
    flex-direction: row-reverse;
  }

  &__avatar {
    width: 72rpx;
    height: 72rpx;
    border-radius: 50%;
    background: #f0f0f0;
    flex-shrink: 0;

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 28rpx;
      font-weight: 600;
      color: #fff;
      background: linear-gradient(135deg, #4f46e5, #7c3aed);
    }

    &--self {
      background: linear-gradient(135deg, #06b6d4, #0891b2);
    }
  }

  &__content {
    max-width: 60%;
    padding: 20rpx 28rpx;
    font-size: 30rpx;
    line-height: 1.5;
    word-break: break-all;
    position: relative;

    &--left {
      background: #fff;
      color: #1a1a1a;
      border-radius: 4rpx 24rpx 24rpx 24rpx;
      margin-left: 16rpx;
      box-shadow: 0 2rpx 8rpx rgba(0, 0, 0, 0.04);
    }

    &--right {
      background: #95ec69;
      color: #1a1a1a;
      border-radius: 24rpx 4rpx 24rpx 24rpx;
      margin-right: 16rpx;
    }
  }
}

@media (prefers-color-scheme: dark) {
  .chat-page {
    background: #121212;

    &__order-bar {
      background: #1e1e1e;
      border-bottom-color: #333;
    }

    &__input-bar {
      background: #1e1e1e;
    }

    &__input {
      background: #2a2a2a;
      color: #f5f5f5;
    }
  }

  .msg-bubble__content--left {
    background: #2a2a2a;
    color: #f5f5f5;
  }

  .msg-bubble__content--right {
    background: #3d6b1f;
    color: #f5f5f5;
  }

  /* AF1: 撤回/引用样式 */
  .msg-bubble__recalled {
    width: 100%; text-align: center; font-size: 22rpx; color: #999;
    padding: 8rpx 0; font-style: italic;
  }
  .msg-bubble__quote {
    background: rgba(0,0,0,0.08); border-radius: 8rpx; padding: 6rpx 12rpx;
    margin-bottom: 6rpx; border-left: 3rpx solid rgba(255,255,255,0.4);
  }
  .msg-bubble__quote-text {
    font-size: 22rpx; color: rgba(255,255,255,0.7);
  }

  .msg-time {
    color: #555;
  }
}
</style>
