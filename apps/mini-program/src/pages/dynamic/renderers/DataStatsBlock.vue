<template>
  <view :style="{ background: props.bgColor || '#fff', borderRadius: (props.borderRadius || 12) * 2 + 'rpx', display: 'flex', flexWrap: 'wrap' }">
    <view v-for="(stat, i) in parseList(props.stats)" :key="i" :style="{ width: (100 / (props.columns || 3)) + '%', textAlign: 'center', padding: '24rpx 16rpx', boxSizing: 'border-box' }">
      <text style="font-size: 48rpx; display: block">{{ stat.icon }}</text>
      <view style="margin-top: 8rpx">
        <text style="font-size: 40rpx; font-weight: bold; color: #4f46e5">{{ stat.value }}</text>
        <text style="font-size: 24rpx; color: #999">{{ stat.unit }}</text>
      </view>
      <text style="font-size: 24rpx; color: #999; margin-top: 4rpx; display: block">{{ stat.label }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
