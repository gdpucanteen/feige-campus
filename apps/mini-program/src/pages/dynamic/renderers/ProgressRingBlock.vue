<template>
  <view :style="getWrapperStyle(p)">
    <view :style="{ position: 'relative', width: ((toNumber(p.size, 120)) * 2) + 'rpx', height: ((toNumber(p.size, 120)) * 2) + 'rpx', margin: '0 auto' }">
      <view :style="getProgressRingStyle(p)" />
      <view :style="getProgressRingInnerStyle(p)" />
      <view style="position: absolute; top: 0; left: 0; right: 0; bottom: 0; display: flex; align-items: center; justify-content: center">
        <text style="font-size: 32rpx; font-weight: bold; color: #4f46e5">{{ Math.round(getProgressPercent(p.value, p.max)) }}%</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, getProgressRingStyle, getProgressRingInnerStyle, getProgressPercent, toNumber } from './composables'
import { computed } from 'vue'

interface ProgressRingBlockData {
  value?: number
  max?: number
  size?: number
  strokeWidth?: number
  ringColor?: string
  trackColor?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: ProgressRingBlockData
}

const props = defineProps<{ block: BlockData; props: ProgressRingBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
