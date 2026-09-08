<template>
  <view class="chat-list-page">
    <CustomNavBar :title="t('私信')" show-back />
    <!-- 会话列表 -->
    <view class="chat-list">
      <view
        v-for="item in chatList"
        :key="item.userId || item.chatterId"
        class="chat-item"
        @tap="goChat(item)"
        @longpress="onLongPress(item)"
      >
        <view class="chat-item__avatar-wrap">
          <image
            v-if="item.headimgUrl"
            class="chat-item__avatar"
            :src="item.headimgUrl"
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
          <text class="chat-item__last">{{ item.messageContent || t('暂无消息') }}</text>
        </view>
      </view>

      <!-- 空状态 -->
      <view v-if="!loading && chatList.length === 0" class="chat-empty">
        <text style="font-size: 80rpx">💬</text>
        <text class="chat-empty__text">{{ t('暂无私信') }}</text>
        <text class="chat-empty__hint">{{ t('去帖子评论区找同学聊聊吧') }}</text>
      </view>

      <!-- 加载骨架 -->
      <Skeleton v-if="loading" type="default" :count="5" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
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

useDidShow(async () => {
  await loadList()
})

const loadList = async () => {
  loading.value = true
  try {
    const res = await chatApi.list()
    chatList.value = Array.isArray(res) ? (res as ChatListItem[]) : ((res as { list?: ChatListItem[] })?.list || [])
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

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
  if (Y === nY) return `${M}${t('月')}${D}${t('日')}`
  return `${Y}${t('年')}${M}${t('月')}${D}${t('日')}`
}
</script>

<style lang="scss">
.chat-list-page {
  min-height: 100vh;
  background: #f5f5f5;
}

.chat-list {
  padding: 12rpx;
}

.chat-item {
  display: flex;
  align-items: center;
  background: #fff;
  border-radius: 16rpx;
  padding: 24rpx;
  margin-bottom: 12rpx;
  position: relative;
  transition: all 0.15s;

  &:active {
    background: #f9f9f9;
  }

  &__avatar-wrap {
    position: relative;
    flex-shrink: 0;
  }

  &__avatar {
    width: 88rpx;
    height: 88rpx;
    border-radius: 50%;
    background: #f0f0f0;

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 36rpx;
      font-weight: 600;
      color: #fff;
      background: linear-gradient(135deg, #4f46e5, #7c3aed);
    }
  }

  &__badge {
    position: absolute;
    top: -6rpx;
    right: -6rpx;
    background: #ff4d4f;
    color: #fff;
    font-size: 20rpx;
    min-width: 32rpx;
    height: 32rpx;
    border-radius: 16rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 0 8rpx;
    border: 2rpx solid #fff;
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
    font-size: 30rpx;
    font-weight: 600;
    color: #1a1a1a;
    max-width: 360rpx;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__verified {
    font-size: 20rpx;
    color: #4caf50;
  }

  &__time {
    font-size: 22rpx;
    color: #ccc;
    flex-shrink: 0;
  }

  &__last {
    display: block;
    font-size: 24rpx;
    color: #999;
    margin-top: 8rpx;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.chat-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 160rpx 0;

  &__text {
    font-size: 28rpx;
    color: #999;
    margin-top: 16rpx;
  }

  &__hint {
    font-size: 24rpx;
    color: #ccc;
    margin-top: 8rpx;
  }
}

@media (prefers-color-scheme: dark) {
  .chat-list-page {
    background: #121212;
  }
  .chat-item {
    background: #1e1e1e;
    &:active {
      background: #2a2a2a;
    }
    &__name {
      color: #f5f5f5;
    }
    &__last {
      color: #666;
    }
  }
}
</style>
