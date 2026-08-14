<template>
  <view :style="getStatCardStyle(props)">
    <view :style="{ display: 'flex', alignItems: 'center', flexDirection: props.layout === 'vertical' ? 'column' : 'row' }">
      <view :style="{ width: '96rpx', height: '96rpx', borderRadius: '24rpx', background: props.iconBg || 'rgba(255,255,255,0.2)', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '48rpx' }">
        <text>{{ props.icon || '📊' }}</text>
      </view>
      <view :style="{ flex: 1, marginLeft: props.layout === 'vertical' ? '0' : '32rpx', textAlign: props.layout === 'vertical' ? 'center' : 'left', marginTop: props.layout === 'vertical' ? '16rpx' : '0' }">
        <text :style="{ fontSize: '24rpx', color: props.textColor || '#fff', opacity: 0.8 }">{{ props.label }}</text>
        <view style="display: flex; align-items: baseline">
          <text :style="{ fontSize: '56rpx', fontWeight: '800', color: props.textColor || '#fff' }">{{ props.value }}</text>
          <text :style="{ fontSize: '26rpx', color: props.textColor || '#fff', opacity: 0.7, marginLeft: '8rpx' }">{{ props.unit }}</text>
        </view>
        <text v-if="props.trendType !== 'none' && props.trend" :style="{ fontSize: '24rpx', color: props.trendType === 'up' ? '#4ade80' : '#f87171', marginTop: '4rpx' }">{{ props.trendType === 'up' ? '↑' : '↓' }} {{ props.trend }}%</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getStatCardStyle } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
