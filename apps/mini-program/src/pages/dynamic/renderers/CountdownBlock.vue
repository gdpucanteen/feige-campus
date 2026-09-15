<template>
  <view :style="getWrapperStyle(p)">
    <view style="text-align: center; padding: 24rpx">
      <text style="font-size: 48rpx; font-weight: bold; color: #ff4d4f">{{ remaining }}</text>
      <text style="font-size: 24rpx; color: #999; display: block; margin-top: 8rpx">{{ p.label || '距活动结束' }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'
import { getCountdownText, type CountdownViewModel } from '../countdown-ticker'

interface CountdownBlockData {
  endTime?: string
  label?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  id?: string
  type?: string
  props?: CountdownBlockData
}

const props = defineProps<{ block: BlockData; props: CountdownBlockData; countdownMap?: Record<string, CountdownViewModel> }>()
const p = computed(() => props.props || props.block?.props || {})
const remaining = computed(() => getCountdownText(props.countdownMap?.[props.block?.id || '']))
</script>
