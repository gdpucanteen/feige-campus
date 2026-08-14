<template>
  <view :style="{ background: 'linear-gradient(90deg, ' + (props.bgColor || '#fff7e6') + ', ' + (props.bgColor || '#fff7e6') + 'dd)', padding: '16rpx 24rpx', display: 'flex', alignItems: 'center', borderRadius: (props.borderRadius || 0) * 2 + 'rpx' }">
    <text style="font-size: 32rpx; margin-right: 16rpx; flex-shrink: 0">{{ props.icon || '📢' }}</text>
    <view style="flex: 1; overflow: hidden">
      <text v-if="props.scrollable" :style="{ color: props.textColor || '#fa8c16', fontSize: '26rpx', overflow: 'hidden' }">
        <text class="notice-scroll" :style="{ animationDuration: (props.speed || 60) / 8 + 's' }">{{ props.text }}</text>
      </text>
      <text v-else :style="{ color: props.textColor || '#fa8c16', fontSize: '26rpx', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }">{{ props.text }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
