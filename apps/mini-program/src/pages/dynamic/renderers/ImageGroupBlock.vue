<template>
  <view :style="getWrapperStyle(p)">
    <view v-for="(img, i) in parseList<{ src: string; url?: string }>(p.images)" :key="i" style="margin-bottom: 16rpx">
      <image :src="img.src" mode="aspectFill" style="width:100%;border-radius: 16rpx" @tap="navigateTo(img.url || '')" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, parseList, navigateTo } from './composables'
import { computed } from 'vue'

interface ImageGroupBlockData {
  images?: Array<{ src: string; url?: string }> | string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: ImageGroupBlockData
}

const props = defineProps<{ block: BlockData; props: ImageGroupBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
