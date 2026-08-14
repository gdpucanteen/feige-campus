<template>
  <view style="display: flex; flex-direction: column; align-items: center; justify-content: center">
    <view :style="{ position: 'relative', width: (props.size || 120) * 2 + 'rpx', height: (props.size || 120) * 2 + 'rpx' }">
      <view :style="getProgressRingStyle(props)" />
      <view :style="getProgressRingInnerStyle(props)" />
      <view :style="{ position: 'absolute', top: '50%', left: '50%', transform: 'translate(-50%, -50%)', textAlign: 'center' }">
        <text v-if="props.showLabel" :style="{ fontSize: (props.labelFontSize || 20) * 2 + 'rpx', fontWeight: '700', color: props.labelColor || '#333' }">{{ props.labelText || (props.value + '%') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getProgressRingStyle, getProgressRingInnerStyle } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
