<template>
  <view :style="getWrapperStyle(p)" @tap="goChatList">
    <view class="chat-entry">
      <view class="chat-entry__left">
        <view class="chat-entry__avatar">💬</view>
        <view class="chat-entry__info">
          <text class="chat-entry__title">私信</text>
          <text v-if="previewText" class="chat-entry__preview">{{ previewText }}</text>
        </view>
      </view>
      <view v-if="unreadCount > 0" class="chat-entry__badge">
        <text class="chat-entry__badge-num">{{ unreadCount > 99 ? '99+' : unreadCount }}</text>
      </view>
      <text class="chat-entry__arrow">›</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { chatApi, remindApi } from '@/services/api'
import { getWrapperStyle } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const unreadCount = ref(0)
const previewText = ref('')

const goChatList = () => {
  Taro.navigateTo({ url: '/pages/chat-list/index' })
}

onMounted(async () => {
  try {
    const res = await chatApi.list()
    const list = (res as { lastMessage?: string }[]) || []
    if (list.length > 0) {
      previewText.value = list[0].lastMessage || p.value.previewText as string || ''
    }
    const unread = await remindApi.unread()
    unreadCount.value = unread ?? 0
  } catch {
    // 静默失败
  }
})
</script>

<style scoped>
.chat-entry { display: flex; align-items: center; gap: 16rpx; }
.chat-entry__left { flex: 1; display: flex; align-items: center; gap: 16rpx; }
.chat-entry__avatar { width: 72rpx; height: 72rpx; border-radius: 50%; background: rgba(79, 70, 229, 0.08); display: flex; align-items: center; justify-content: center; font-size: 36rpx; }
.chat-entry__info { flex: 1; }
.chat-entry__title { font-size: 28rpx; font-weight: 600; color: var(--text-primary); display: block; }
.chat-entry__preview { font-size: 24rpx; color: var(--text-tertiary); display: block; margin-top: 4rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.chat-entry__badge { background: var(--danger); border-radius: 50%; min-width: 36rpx; height: 36rpx; display: flex; align-items: center; justify-content: center; padding: 0 8rpx; }
.chat-entry__badge-num { font-size: 20rpx; color: #fff; }
.chat-entry__arrow { font-size: 36rpx; color: var(--text-disabled); }
</style>
