<template>
  <view>
    <view v-if="props.labelPosition === 'top'" style="display: flex; justify-content: space-between; margin-bottom: 12rpx">
      <text style="font-size: 26rpx; color: #666">{{ props.labelText || (props.value + '%') }}</text>
    </view>
    <view style="display: flex; align-items: center">
      <view :style="{ flex: 1, height: (props.height || 12) * 2 + 'rpx', background: props.trackColor || '#e8e8e8', borderRadius: (props.borderRadius || 6) * 2 + 'rpx', overflow: 'hidden', position: 'relative' }">
        <view :style="getProgressBarStyle(props)" />
      </view>
      <text v-if="props.showLabel && props.labelPosition === 'right'" style="font-size: 26rpx; color: #666; margin-left: 16rpx; min-width: 80rpx; text-align: right">{{ props.labelText || (props.value + '%') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getProgressBarStyle } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
