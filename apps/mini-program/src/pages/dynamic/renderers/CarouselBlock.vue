<template>
  <swiper
    :indicator-dots="props.indicatorDots !== false" :autoplay="props.autoplay" :interval="props.interval || 3000"
    :circular="props.circular !== false"
    :style="{ height: (props.height || 160) * 2 + 'rpx' }">
    <swiper-item v-for="(img, i) in parseList(props.images)" :key="i" @tap="navigateTo(img.url)">
      <image :src="img.src" mode="aspectFill" style="width:100%;height:100%" />
    </swiper-item>
  </swiper>
</template>

<script setup lang="ts">
import { parseList, navigateTo } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
