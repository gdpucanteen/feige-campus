<template>
  <view :style="getWrapperStyle(p)">
    <view style="position: relative; width: 100%; height: 24rpx; background: #e8e8e8; border-radius: 12rpx; overflow: hidden">
      <view :style="getProgressBarStyle(p)" />
    </view>
    <view v-if="p.label && p.labelPosition !== 'none'" style="margin-top: 8rpx">
      <text style="font-size: 22rpx; color: #999">{{ p.label }}: {{ Math.round(getProgressPercent(p.value, p.max)) }}%</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, getProgressBarStyle, getProgressPercent } from './composables'
import { computed } from 'vue'

interface ProgressBarBlockData {
  value?: number
  max?: number
  label?: string
  labelPosition?: string
  barColor?: string
  barColorTo?: string
  striped?: boolean
  animated?: boolean
  borderRadius?: number
  bgColor?: string
}

interface BlockData {
  type?: string
  props?: ProgressBarBlockData
}

const props = defineProps<{ block: BlockData; props: ProgressBarBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
