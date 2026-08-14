<template>
  <view :style="{ display: 'flex', flexDirection: props.direction, justifyContent: props.justify, alignItems: props.align, gap: (props.gap || 8) * 2 + 'rpx' }">
    <view v-for="(child, i) in parseList(props.children)" :key="i" :style="{ background: child.bgColor, padding: '24rpx 32rpx', borderRadius: '12rpx', fontSize: '26rpx', flex: 1, textAlign: 'center' }">{{ child.text }}</view>
  </view>
</template>

<script setup lang="ts">
import { parseList } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
