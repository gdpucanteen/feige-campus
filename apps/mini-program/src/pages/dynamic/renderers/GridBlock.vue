<template>
  <view :style="{ background: props.bgColor || '#fff' }">
    <view :style="{ display: 'flex', flexWrap: 'wrap' }">
      <view v-for="(item, i) in parseList(props.items)" :key="i"
        :style="{ width: (100 / (props.columns || 4)) + '%', display: 'flex', flexDirection: 'column', alignItems: 'center', padding: '16rpx 0' }"
        @tap="navigateTo(item.url)">
        <text :style="{ fontSize: (props.iconSize || 28) * 2 + 'rpx' }">{{ item.icon }}</text>
        <text :style="{ fontSize: (props.textSize || 12) * 2 + 'rpx', color: props.textColor || '#333', marginTop: '8rpx' }">{{ item.text }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
