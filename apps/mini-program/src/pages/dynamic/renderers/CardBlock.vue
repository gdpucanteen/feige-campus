<template>
  <view :style="{ background: props.bgColor || '#fff', borderRadius: (props.borderRadius || 12) * 2 + 'rpx', boxShadow: props.shadow ? '0 4rpx 24rpx rgba(0,0,0,0.08)' : 'none', overflow: 'hidden' }">
    <view v-if="props.showTitle" :style="{ padding: '24rpx 32rpx', fontSize: '32rpx', fontWeight: '600', color: props.titleColor || '#333', borderBottom: '1rpx solid #f5f5f5' }">{{ props.title }}</view>
    <view :style="{ padding: (props.bodyPadding || 12) * 2 + 'rpx', fontSize: '28rpx', color: '#666', lineHeight: 1.6 }">{{ props.content }}</view>
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
