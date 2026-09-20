<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: grid; grid-template-columns: repeat(4, 1fr); gap: 16rpx">
      <view v-for="(item, i) in parseList<IconItem>(p.items)" :key="i" style="display: flex; flex-direction: column; align-items: center" hover-class="h-dim" :hover-stay-time="90" @tap="navigateTo(item.url || '')">
        <view style="width: 88rpx; height: 88rpx; border-radius: 24rpx; background: #f5f5f5; display: flex; align-items: center; justify-content: center">
          <text class="fs-40">{{ item.icon || '📋' }}</text>
        </view>
        <text style="font-size: 22rpx; color: #666; margin-top: 8rpx; text-align: center">{{ item.text }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, parseList, navigateTo } from './composables'
import { computed } from 'vue'

interface IconItem {
  icon?: string
  text?: string
  url?: string
}

interface IconListBlockData {
  items?: IconItem[] | string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: IconListBlockData
}

const props = defineProps<{ block: BlockData; props: IconListBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
