<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; align-items: center; background: #f5f5f5; borderRadius: 40rpx; padding: 16rpx 24rpx">
      <text style="font-size: 28rpx; color: #999; margin-right: 8rpx">🔍</text>
      <input type="text" :placeholder="p.placeholder || '搜索'" style="flex: 1; font-size: 26rpx; border: none; background: transparent" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface SearchBarBlockData {
  placeholder?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: SearchBarBlockData
}

const props = defineProps<{ block: BlockData; props: SearchBarBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
