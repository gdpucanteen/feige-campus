<template>
  <view :style="{ background: props.bgColor || '#fff', borderRadius: (props.borderRadius || 12) * 2 + 'rpx' }">
    <view v-for="(step, i) in parseList(props.steps)" :key="i" :style="{ display: 'flex', gap: '24rpx', padding: '24rpx 32rpx', position: 'relative' }">
      <view :style="{ width: '64rpx', height: '64rpx', borderRadius: '50%', background: props.activeColor || '#4f46e5', color: '#fff', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '28rpx', fontWeight: 'bold', flexShrink: 0 }">
        <text v-if="!step.icon">{{ i + 1 }}</text>
        <text v-else style="font-size: 32rpx">{{ step.icon }}</text>
      </view>
      <view style="flex: 1">
        <text style="font-size: 28rpx; font-weight: 600">{{ step.title }}</text>
        <text style="font-size: 24rpx; color: #999; margin-top: 4rpx; display: block">{{ step.desc }}</text>
      </view>
      <view v-if="i < parseList(props.steps).length - 1" :style="{ position: 'absolute', left: '64rpx', top: '88rpx', bottom: '-24rpx', width: '4rpx', background: props.activeColor || '#4f46e5', opacity: 0.2 }" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
