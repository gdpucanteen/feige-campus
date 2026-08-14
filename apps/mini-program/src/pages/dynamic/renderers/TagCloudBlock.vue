<template>
  <view :style="{ background: props.bgColor || '#fff', borderRadius: (props.borderRadius || 12) * 2 + 'rpx', padding: (props.paddingTop || 16) * 2 + 'rpx ' + '32rpx' }">
    <scroll-view v-if="props.layout === 'scroll'" scroll-x style="white-space: nowrap">
      <text v-for="(tag, i) in parseList(props.tags)" :key="i"
        :style="getTagStyle(tag, props)"
        @tap="navigateTo(tag.url)">{{ tag.text }}</text>
    </scroll-view>
    <view v-else style="display: flex; flex-wrap: wrap">
      <text v-for="(tag, i) in parseList(props.tags)" :key="i"
        :style="getTagStyle(tag, props)"
        @tap="navigateTo(tag.url)">{{ tag.text }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo, getTagStyle } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
