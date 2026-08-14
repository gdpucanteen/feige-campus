<template>
  <view :style="{ background: 'linear-gradient(135deg, ' + (props.gradientFrom || '#667eea') + ', ' + (props.gradientTo || '#764ba2') + ')', borderRadius: (props.borderRadius || 16) * 2 + 'rpx', padding: '40rpx 32rpx', overflow: 'hidden' }">
    <view style="display: flex; align-items: center">
      <image v-if="props.avatar" :src="props.avatar" mode="aspectFill" style="width: 112rpx; height: 112rpx; border-radius: 50%; flex-shrink: 0; border: 4rpx solid rgba(255,255,255,0.3)" />
      <view v-else style="width: 112rpx; height: 112rpx; border-radius: 50%; background: rgba(255,255,255,0.2); display: flex; align-items: center; justify-content: center; flex-shrink: 0">
        <text style="font-size: 44rpx; font-weight: 700; color: #fff">{{ (props.name || 'U')[0] }}</text>
      </view>
      <view style="margin-left: 32rpx">
        <text style="font-size: 36rpx; font-weight: 700; color: #fff">{{ props.name }}</text>
        <text style="font-size: 26rpx; color: rgba(255,255,255,0.8); display: block; margin-top: 4rpx">{{ props.position }}</text>
      </view>
    </view>
    <view style="margin-top: 32rpx; display: flex; flex-direction: column">
      <view style="display: flex; align-items: center; margin-bottom: 16rpx">
        <text style="font-size: 28rpx; margin-right: 16rpx">📞</text>
        <text style="font-size: 26rpx; color: rgba(255,255,255,0.9)">{{ props.phone }}</text>
      </view>
      <view v-if="props.showEmail && props.email" style="display: flex; align-items: center; margin-bottom: 16rpx">
        <text style="font-size: 28rpx; margin-right: 16rpx">✉️</text>
        <text style="font-size: 26rpx; color: rgba(255,255,255,0.9)">{{ props.email }}</text>
      </view>
      <view v-if="props.showAddress && props.address" style="display: flex; align-items: flex-start">
        <text style="font-size: 28rpx; margin-right: 16rpx">📍</text>
        <text style="font-size: 26rpx; color: rgba(255,255,255,0.9); flex: 1">{{ props.address }}</text>
      </view>
    </view>
    <view v-if="props.showCallButton" style="margin-top: 32rpx" @tap="handleCall(props.phone)">
      <view style="padding: 20rpx; border-radius: 16rpx; background: rgba(255,255,255,0.2); display: flex; align-items: center; justify-content: center">
        <text style="font-size: 28rpx; font-weight: 600; color: #fff">📞 拨打电话</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { handleCall } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
