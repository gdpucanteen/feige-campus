<template>
  <view :style="{ background: props.bgColor || '#fff', borderRadius: (props.borderRadius || 12) * 2 + 'rpx', overflow: 'hidden' }">
    <view v-for="(item, i) in parseList(props.items)" :key="i"
      :style="{ display: 'flex', alignItems: 'center', padding: '24rpx 32rpx', borderBottom: (props.showDivider && i < parseList(props.items).length - 1) ? '1rpx solid #f5f5f5' : 'none' }"
      @tap="navigateTo(item.url)">
      <view :style="{ width: '72rpx', height: '72rpx', borderRadius: '16rpx', background: props.iconBg || '#f5f3ff', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '36rpx', flexShrink: 0 }">
        <text>{{ item.icon || '📋' }}</text>
      </view>
      <view style="flex: 1; margin-left: 24rpx">
        <text :style="{ fontSize: (props.textSize || 14) * 2 + 'rpx', fontWeight: '600', color: '#333' }">{{ item.text }}</text>
        <text v-if="item.desc" :style="{ fontSize: (props.descSize || 12) * 2 + 'rpx', color: '#999', display: 'block', marginTop: '4rpx' }">{{ item.desc }}</text>
      </view>
      <text v-if="props.showArrow" style="color: #ccc; font-size: 32rpx">›</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
