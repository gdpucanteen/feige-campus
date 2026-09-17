<template>
  <view :style="getWrapperStyle(p)">
    <image :src="ossImage(p.src, 750)" mode="aspectFill" :style="{ width: '100%', height: (toNumber(p.height, 200)) * 2 + 'rpx', borderRadius: (toNumber(p.borderRadius, 8)) * 2 + 'rpx' }" @tap="handleAction(p)" />
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { getWrapperStyle, handleAction , toNumber } from './composables'
import { computed } from 'vue'

interface ImageBlockData {
  src?: string
  height?: number
  borderRadius?: number
  actionType?: string
  actionUrl?: string
  bgColor?: string
  marginTop?: number
  marginBottom?: number
}

interface BlockData {
  type?: string
  props?: ImageBlockData
}

const props = defineProps<{ block: BlockData; props: ImageBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
