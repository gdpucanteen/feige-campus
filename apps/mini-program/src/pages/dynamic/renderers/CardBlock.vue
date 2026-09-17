<template>
  <view :style="getWrapperStyle(p)">
    <view v-if="p.image" style="position: relative">
      <image :src="p.image" mode="aspectFill" style="width: 100%; height: 360rpx; border-radius: 16rpx" />
      <view v-if="p.title" style="position: absolute; bottom: 0; left: 0; right: 0; padding: 24rpx; background: linear-gradient(transparent, rgba(0,0,0,0.6)); border-radius: 0 0 16rpx 16rpx">
        <text style="color: #fff; font-size: 32rpx; font-weight: 600">{{ p.title }}</text>
      </view>
    </view>
    <view v-else style="padding: 24rpx">
      <text style="font-size: 32rpx; font-weight: 600">{{ p.title }}</text>
      <text v-if="p.desc" style="font-size: 26rpx; color: #999; display: block; margin-top: 8rpx">{{ p.desc }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface CardBlockData {
  title?: string
  desc?: string
  image?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: CardBlockData
}

const props = defineProps<{ block: BlockData; props: CardBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
