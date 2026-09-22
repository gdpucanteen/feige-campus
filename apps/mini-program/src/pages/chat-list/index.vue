<template>
  <view class="chat-list-page">
    <CustomNavBar :title="t('私信')" show-back />
    <!-- 三态：加载骨架 / 错误态 / 空态 / 会话列表 -->
    <view class="chat-list">
      <!-- 加载骨架 -->
      <Skeleton v-if="loading" type="user-list" :count="5" />

      <!-- P1-15: 错误态（加载失败，可重试） -->
      <ErrorState v-else-if="loadError" :text="t('会话列表加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />

      <!-- 空状态 -->
      <EmptyState v-else-if="chatList.length === 0" type="message" :text="t('暂无私信')" :hint="t('去帖子评论区找同学聊聊吧')" />

      <!-- 会话列表 -->
      <template v-else>
        <view
          v-for="item in chatList"
          :key="item.userId || item.chatterId"
          class="chat-item t-press"
          hover-class="h-card" :hover-start-time="0" :hover-stay-time="100"
          @tap="goChat(item)"
          @longpress="onLongPress(item)"
        >
          <view class="chat-item__avatar-wrap">
            <image
              v-if="item.headimgUrl"
              class="chat-item__avatar"
              :src="ossImage(item.headimgUrl, 96, 96)"
              mode="aspectFill"
            />
            <view v-else class="chat-item__avatar chat-item__avatar--placeholder">
              <text>{{ (item.nickName || 'U')[0] }}</text>
            </view>
            <view v-if="item.unReadNum > 0" class="chat-item__badge">
              {{ item.unReadNum > 99 ? '99+' : item.unReadNum }}
            </view>
          </view>
          <view class="chat-item__body">
            <view class="chat-item__top">
              <view class="chat-item__name-row">
                <text class="chat-item__name">{{ item.nickName || t('校园用户') }}</text>
                <text v-if="item.userState === 2" class="chat-item__verified">✓</text>
              </view>
              <text class="chat-item__time">{{ formatTime(item.createTime) }}</text>
            </view>
            <text class="chat-item__last">{{ lastMessageText(item) }}</text>
          </view>
        </view>
      </template>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
import { chatApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface ChatListItem {
  userId: string
  /** BUG-10: 后端 Chat 实体字段为 chatterId（双 t） */
  chatterId?: string
  headimgUrl: string
  nickName: string
  unReadNum: number
  messageContent: string
  createTime: string
  userState: number
  orderId?: string
  isOpen?: number
}

const chatList = ref<ChatListItem[]>([])
const loading = ref(true)
// P1-15: 加载失败态（内联 ErrorState + 重试，替代纯 toast）
const loadError = ref(false)

useDidShow(async () => {
  await loadList()
})

const loadList = async () => {
  loading.value = true
  loadError.value = false
  try {
    const res = await chatApi.list()
    chatList.value = Array.isArray(res) ? (res as ChatListItem[]) : ((res as { list?: ChatListItem[] })?.list || [])
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

// P1-15: 错误态重试
const handleRetry = () => { loadList() }

const goChat = (item: ChatListItem) => {
  if (item.isOpen === 0) {
    Taro.showToast({ title: t('该私信通道已关闭'), icon: 'none' })
    return
  }
  const params: Record<string, string> = {
    userId: item.userId,
    nickName: encodeURIComponent(item.nickName || ''),
    headimgUrl: encodeURIComponent(item.headimgUrl || ''),
  }
  if (item.orderId) params.orderId = item.orderId
  const qs = Object.entries(params).map(([k, v]) => `${k}=${v}`).join('&')
  Taro.navigateTo({ url: `/pages/chat/index?${qs}` })
}

const onLongPress = (item: ChatListItem) => {
  Taro.showActionSheet({
    itemList: [t('删除会话')],
    success: (res) => {
      if (res.tapIndex === 0) {
        Taro.showModal({
          title: t('提示'),
          content: t('确定删除与该用户的会话吗？'),
          success: async (modalRes) => {
            if (modalRes.confirm) {
              try {
                await chatApi.delete(item.userId, item.orderId ? 'taskChat' : 'chat', item.orderId)
                chatList.value = chatList.value.filter(
                  (c) => c.userId !== item.userId
                )
                Taro.showToast({ title: t('已删除'), icon: 'none', duration: 800 })
              } catch {
                Taro.showToast({ title: t('删除失败'), icon: 'none' })
              }
            }
          },
        })
      }
    },
  })
}

/** 格式化时间显示 */
/** P1-2: 会话最后一条消息摘要 — 图片消息显示占位文案 */
const lastMessageText = (item: { messageType?: number; messageContent?: string }): string => {
  if (item.messageType === 3) return t('[图片]')
  if (item.messageType === 10) return t('[商品卡片]')
  return item.messageContent || t('暂无消息')
}

const formatTime = (timeStr: string): string => {
  if (!timeStr) return ''
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const old = new Date(timeStr.replace(' ', 'T'))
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
  if (Y === nY) return `${M}${t('月')}${D}${t('日')}`
  return `${Y}${t('年')}${M}${t('月')}${D}${t('日')}`
}
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.chat-list-page {
  min-height: 100vh;
  background: var(--bg-primary);
}

.chat-list {
  padding: 12rpx var(--space-gutter) calc(var(--safe-bottom) + 24rpx);
}

.chat-item {
  display: flex;
  align-items: center;
  background: var(--bg-card);
  border: var(--hairline) solid var(--border-light);
  border-radius: var(--radius-xl);
  padding: 24rpx;
  margin-bottom: 12rpx;
  position: relative;
  box-shadow: var(--shadow-sm);

  &__avatar-wrap {
    position: relative;
    flex-shrink: 0;
  }

  &__avatar {
    width: 92rpx;
    height: 92rpx;
    border-radius: 50%;
    background: var(--bg-fill);
    box-shadow: 0 0 0 1rpx var(--border-light);

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: var(--fs-36);
      font-weight: 600;
      color: var(--accent-contrast);
      background: var(--gradient-accent);
      box-shadow: none;
    }
  }

  &__badge {
    position: absolute;
    top: -6rpx;
    right: -6rpx;
    background: var(--danger);
    color: var(--accent-contrast);
    font-size: var(--fs-20);
    font-weight: 600;
    font-variant-numeric: tabular-nums;
    min-width: 32rpx;
    height: 32rpx;
    border-radius: var(--radius-full);
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 0 8rpx;
    border: 2rpx solid var(--bg-card);
  }

  &__body {
    flex: 1;
    margin-left: 20rpx;
    overflow: hidden;
  }

  &__top {
    display: flex;
    justify-content: space-between;
    align-items: center;
  }

  &__name-row {
    display: flex;
    align-items: center;
    gap: 8rpx;
  }

  &__name {
    font-size: var(--font-md);
    font-weight: 600;
    letter-spacing: -0.3rpx;
    color: var(--text-primary);
    max-width: 360rpx;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__verified {
    font-size: var(--fs-20);
    color: var(--success);
  }

  &__time {
    font-size: var(--fs-22);
    color: var(--text-disabled);
    flex-shrink: 0;
  }

  &__last {
    display: block;
    font-size: var(--fs-24);
    color: var(--text-tertiary);
    margin-top: 8rpx;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
</style>
