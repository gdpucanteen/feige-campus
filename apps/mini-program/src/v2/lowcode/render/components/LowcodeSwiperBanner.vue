<template>
  <view class="lowcode-swiper-banner" :style="{ height: `${rpxLength(height)}` }">
    <swiper :autoplay="autoplay" :interval="intervalMs" circular>
      <swiper-item v-for="slide in slides" :key="slide.assetId">
        <lowcode-image
          :asset="slide"
          fit="cover"
          :resolve-asset="resolveAsset"
          @asset-failed="onAssetFailed"
        />
      </swiper-item>
    </swiper>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import LowcodeImage from './LowcodeImage.vue'

type Slide = { assetId: string; alt?: string }
const props = defineProps<{
  autoplay?: boolean
  intervalMs?: number
  height?: number
  slides?: Slide[]
  resolveAsset?: (assetId: string) => string | Promise<string>
}>()
const emit = defineEmits<{ (e: 'asset-failed', message: string): void }>()
const slides = props.slides ?? []
const autoplay = props.autoplay !== false
const intervalMs = props.intervalMs ?? 4000
const height = props.height ?? 300
function onAssetFailed(message: string): void { emit('asset-failed', message) }
</script>

<style>
.lowcode-swiper-banner { width: 100%; overflow: hidden; border-radius: var(--feige-radius-md); }
.lowcode-swiper-banner swiper, .lowcode-swiper-banner swiper-item { width: 100%; overflow: hidden; }
</style>