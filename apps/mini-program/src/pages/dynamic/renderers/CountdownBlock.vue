<template>
  <view :style="{ background: 'linear-gradient(135deg, ' + (props.bgColor || '#4f46e5') + ', ' + (props.bgColor || '#6366f1') + ')', color: props.textColor || '#fff', textAlign: 'center', padding: (props.paddingTop || 12) * 2 + 'rpx 32rpx', borderRadius: (props.borderRadius || 8) * 2 + 'rpx' }">
    <text :style="{ fontSize: (props.fontSize || 16) * 2 + 'rpx', fontWeight: 600, opacity: 0.9, display: 'block', marginBottom: '16rpx' }">{{ props.label }}</text>
    <view style="display: flex; align-items: center; justify-content: center">
      <view style="display: flex; flex-direction: column; align-items: center">
        <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
          <text style="font-size: 56rpx; font-weight: 800">{{ countdownParts.days }}</text>
        </view>
        <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">天</text>
      </view>
      <text style="font-size: 48rpx; opacity: 0.5; margin: 0 8rpx">:</text>
      <view style="display: flex; flex-direction: column; align-items: center">
        <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
          <text style="font-size: 56rpx; font-weight: 800">{{ countdownParts.hours }}</text>
        </view>
        <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">时</text>
      </view>
      <text style="font-size: 48rpx; opacity: 0.5; margin: 0 8rpx">:</text>
      <view style="display: flex; flex-direction: column; align-items: center">
        <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
          <text style="font-size: 56rpx; font-weight: 800">{{ countdownParts.minutes }}</text>
        </view>
        <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">分</text>
      </view>
      <text style="font-size: 48rpx; opacity: 0.5; margin: 0 8rpx">:</text>
      <view style="display: flex; flex-direction: column; align-items: center">
        <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
          <text style="font-size: 56rpx; font-weight: 800">{{ countdownParts.seconds }}</text>
        </view>
        <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">秒</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any>; countdownMap: Record<string, any> }>()
const countdownParts = computed(() => props.countdownMap[props.block.id] || { days: '00', hours: '00', minutes: '00', seconds: '00' })
</script>
