<template>
  <swiper :style="{ height: (toNumber(p.height, 300)) * 2 + 'rpx', borderRadius: (toNumber(p.borderRadius, 12)) * 2 + 'rpx' }" :autoplay="p.autoplay" :interval="(toNumber(p.interval, 3000))" :circular="true" indicator-dots indicator-color="rgba(255,255,255,0.4)" indicator-active-color="#fff">
    <swiper-item v-for="(item, i) in carouselItems" :key="i">
      <image :src="ossImage(item.src, 750)" mode="aspectFill" style="width:100%;height:100%" @tap="navigateTo(item.url || '')" />
    </swiper-item>
  </swiper>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { parseList, navigateTo , toNumber } from './composables'
import { computed } from 'vue'

interface CarouselItem {
  src: string
  url?: string
}

interface CarouselBlockData {
  // P0修复: 兼容 admin 写入的 `images` 字段，同时保留旧 `items` 兼容
  images?: CarouselItem[] | string
  items?: CarouselItem[] | string
  height?: number
  borderRadius?: number
  autoplay?: boolean
  interval?: number
}

interface BlockData {
  type?: string
  props?: CarouselBlockData
}

const props = defineProps<{ block: BlockData; props: CarouselBlockData }>()
const p = computed(() => props.props || props.block?.props || {})

// P0修复: 优先读 images（admin registry 写入的字段名），回退到 items
const carouselItems = computed(() => {
  const data = p.value
  if (data.images) return parseList<CarouselItem>(data.images)
  if (data.items) return parseList<CarouselItem>(data.items)
  return []
})
</script>
