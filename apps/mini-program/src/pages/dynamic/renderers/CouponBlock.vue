<template>
  <view :style="{ background: props.bgColor || '#ff4d4f', color: props.textColor || '#fff', borderRadius: (props.borderRadius || 8) * 2 + 'rpx', display: 'flex', alignItems: 'center', overflow: 'hidden', opacity: props.expired ? 0.5 : 1 }">
    <view style="flex: 0 0 auto; padding: 24rpx 40rpx; text-align: center; border-right: 2rpx dashed rgba(255,255,255,0.3)">
      <text style="font-size: 48rpx; font-weight: bold">¥{{ props.amount }}</text>
      <text style="font-size: 22rpx; opacity: 0.8; display: block">{{ props.unit }}</text>
    </view>
    <view style="flex: 1; padding: 24rpx">
      <text style="font-size: 28rpx; font-weight: 600">{{ props.title }}</text>
      <text style="font-size: 24rpx; opacity: 0.8; margin-top: 4rpx; display: block">{{ props.desc }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
