<template>
  <view :style="{ background: props.bgColor || '#fff', borderRadius: (props.borderRadius || 16) * 2 + 'rpx', padding: (props.paddingTop || 24) * 2 + 'rpx 40rpx', textAlign: 'center' }">
    <text v-if="props.showTitle" style="font-size: 32rpx; font-weight: 700; color: #333">{{ props.title }}</text>
    <text v-if="props.showDesc" style="font-size: 26rpx; color: #999; display: block; margin-top: 8rpx; margin-bottom: 32rpx">{{ props.desc }}</text>
    <view :style="{ width: (props.qrSize || 160) * 2 + 'rpx', height: (props.qrSize || 160) * 2 + 'rpx', margin: '0 auto', background: '#f5f5f5', borderRadius: '24rpx', display: 'flex', alignItems: 'center', justifyContent: 'center', border: '2rpx solid #e8e8e8' }">
      <text style="font-size: 96rpx; color: #999">📋</text>
    </view>
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
