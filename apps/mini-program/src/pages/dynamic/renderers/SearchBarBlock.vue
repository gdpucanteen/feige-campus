<template>
  <view @tap="onTap">
    <view :style="{ background: props.bgColor || '#f5f5f5', borderRadius: props.shape === 'round' ? '40rpx' : '8rpx', padding: '16rpx 32rpx', display: 'flex', alignItems: 'center' }">
      <text style="font-size: 28rpx; margin-right: 12rpx">🔍</text>
      <text :style="{ color: props.textColor || '#999', fontSize: '26rpx' }">{{ props.placeholder }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { handleAction } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
const { t } = useI18n()
const onTap = () => handleAction(props, t)
</script>
