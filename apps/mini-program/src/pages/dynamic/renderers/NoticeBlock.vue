<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; align-items: center; padding: 16rpx 24rpx; background: #fffbe6; border-radius: 8rpx">
      <view class="fi fi--md fi-megaphone" style="font-size: 28rpx; color: #faad14; margin-right: 8rpx" />
      <text style="font-size: 26rpx; color: #666; flex: 1">{{ p.content || '公告内容' }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface NoticeBlockData {
  content?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: NoticeBlockData
}

const props = defineProps<{ block: BlockData; props: NoticeBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
