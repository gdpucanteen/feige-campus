<template>
  <view :style="getStatCardStyle(p)">
    <text style="font-size: 48rpx; font-weight: bold; color: #fff">{{ p.value }}</text>
    <text style="font-size: 24rpx; color: rgba(255,255,255,0.8); display: block; margin-top: 8rpx">{{ p.label || '统计' }}</text>
    <text v-if="p.desc" style="font-size: 22rpx; color: rgba(255,255,255,0.6); display: block; margin-top: 4rpx">{{ p.desc }}</text>
  </view>
</template>

<script setup lang="ts">
import { getStatCardStyle } from './composables'
import { computed } from 'vue'

interface StatCardBlockData {
  label?: string
  value?: string | number
  desc?: string
  gradientFrom?: string
  gradientTo?: string
  borderRadius?: number
  paddingTop?: number
}

interface BlockData {
  type?: string
  props?: StatCardBlockData
}

const props = defineProps<{ block: BlockData; props: StatCardBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
