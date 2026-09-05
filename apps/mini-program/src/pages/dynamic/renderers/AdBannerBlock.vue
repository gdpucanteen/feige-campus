<template>
  <view :style="getWrapperStyle(p)">
    <image :src="p.src" mode="aspectFill" :style="{ width: '100%', height: (toNumber(p.height, 120)) * 2 + 'rpx', borderRadius: (toNumber(p.borderRadius, 8)) * 2 + 'rpx' }" @tap="handleAction(p)" />
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, handleAction , toNumber } from './composables'
import { computed } from 'vue'

interface AdBannerBlockData {
  src?: string
  height?: number
  borderRadius?: number
  actionType?: string
  actionUrl?: string
  bgColor?: string
}

interface BlockData {
  type?: string
  props?: AdBannerBlockData
}

const props = defineProps<{ block: BlockData; props: AdBannerBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
