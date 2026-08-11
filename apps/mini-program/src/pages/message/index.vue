<template>
  <view class="message-page">
    <CustomNavBar :title="t('消息')" transparent />
    <view class="msg-list">
      <view v-for="item in chatList" :key="item.chaterId" class="msg-item" @tap="goChat(item)">
        <image class="msg-item__avatar" :src="item.headimgUrl || ''" mode="aspectFill" />
        <view class="msg-item__body">
          <view class="msg-item__top">
            <text class="msg-item__name">{{ item.nickName }}</text>
            <text class="msg-item__time">{{ item.lastTime }}</text>
          </view>
          <text class="msg-item__last">{{ item.lastMessage }}</text>
        </view>
        <view v-if="item.unread > 0" class="msg-item__badge">{{ item.unread }}</view>
      </view>
      <view v-if="chatList.length === 0" class="msg-empty">
        <text style="font-size: 80rpx">💬</text>
        <text class="msg-empty__text">{{ t('暂无消息') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { chatApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface ChatListItem {
  chaterId: string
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

useDidShow(async () => {
  try {
    const res = await chatApi.list()
    chatList.value = Array.isArray(res) ? (res as ChatListItem[]) : ((res as { list?: ChatListItem[] })?.list || [])
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  }
})

const goChat = (item: ChatListItem) => {
  const userId = item.userId || item.chaterId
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
</script>

<style lang="scss">
.message-page { min-height: 100vh; background: #f5f5f5; }
.msg-list { padding: 16rpx; }
.msg-item { display: flex; align-items: center; background: #fff; border-radius: 12rpx; padding: 24rpx; margin-bottom: 12rpx; position: relative; }
.msg-item__avatar { width: 80rpx; height: 80rpx; border-radius: 50%; background: #f0f0f0; }
.msg-item__body { flex: 1; margin-left: 16rpx; }
.msg-item__top { display: flex; justify-content: space-between; }
.msg-item__name { font-size: 28rpx; font-weight: 600; }
.msg-item__time { font-size: 22rpx; color: #ccc; }
.msg-item__last { display: block; font-size: 24rpx; color: #999; margin-top: 4rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.msg-item__badge { position: absolute; top: 16rpx; right: 16rpx; background: #ff4d4f; color: #fff; font-size: 20rpx; min-width: 32rpx; height: 32rpx; border-radius: 16rpx; display: flex; align-items: center; justify-content: center; padding: 0 8rpx; }
.msg-empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
.msg-empty__text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
</style>
