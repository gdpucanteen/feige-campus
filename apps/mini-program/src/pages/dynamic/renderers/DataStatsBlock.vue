<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; justify-content: space-around; padding: 24rpx 0">
      <view v-for="(stat, i) in statItems" :key="i" style="text-align: center">
        <view style="display: flex; align-items: baseline; justify-content: center">
          <text style="font-size: 40rpx; font-weight: bold; color: #4f46e5">{{ stat.value }}</text>
          <text v-if="stat.unit" style="font-size: 22rpx; color: #999; margin-left: 4rpx">{{ stat.unit }}</text>
        </view>
        <text v-if="stat.icon" style="font-size: 28rpx">{{ stat.icon }}</text>
        <text style="font-size: 22rpx; color: #999; display: block; margin-top: 4rpx">{{ stat.label }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, parseList } from './composables'
import { computed } from 'vue'

interface StatItem {
  label: string
  value: string | number
  unit?: string
  icon?: string
}

interface DataStatsBlockData {
  // P0修复: 兼容 admin 写入的 `stats` 字段，同时保留旧 `items` 兼容
  stats?: StatItem[] | string
  items?: StatItem[] | string
  columns?: number
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: DataStatsBlockData
}

const props = defineProps<{ block: BlockData; props: DataStatsBlockData }>()
const p = computed(() => props.props || props.block?.props || {})

// P0修复: 优先读 stats（admin registry 写入的字段名），回退到 items
const statItems = computed(() => {
  const data = p.value
  if (data.stats) return parseList<StatItem>(data.stats)
  if (data.items) return parseList<StatItem>(data.items)
  return []
})
</script>
