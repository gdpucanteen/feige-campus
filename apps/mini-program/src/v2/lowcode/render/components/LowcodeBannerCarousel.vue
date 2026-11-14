<template>
  <view class="lowcode-banner-carousel" :style="rootStyle">
    <swiper
      class="lowcode-banner-carousel__swiper"
      :style="swiperStyle"
      :autoplay="autoPlay"
      :interval="interval"
      circular
      @change="onChange"
    >
      <swiper-item v-for="(slide, index) in images" :key="index" @tap.stop="onTap">
        <image class="lowcode-banner-carousel__img" :src="slide.url" mode="aspectFill" />
      </swiper-item>
    </swiper>
    <view v-if="showDots && images.length > 1" class="lowcode-banner-carousel__dots">
      <text
        v-for="(slide, index) in images"
        :key="index"
        class="lowcode-banner-carousel__dot"
        :class="{ 'is-active': index === current }"
      />
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 轮播 Banner（URL 直出）：横向 swiper + 底部指示点，图片圆角。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId；
 * 自动播放/间隔/指示点均可 props 关闭，缺省开。
 */
import { computed, ref } from 'vue'

export interface BannerImage {
  url: string
  link?: string
}

const props = defineProps<{
  images?: BannerImage[]
  height?: number
  radius?: number
  autoPlay?: boolean
  interval?: number
  showDots?: boolean
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const images = props.images ?? []
const autoPlay = props.autoPlay !== false
const interval = props.interval ?? 3000
const showDots = props.showDots !== false
const current = ref(0)

const rootStyle = computed(() => ({
  borderRadius: `${props.radius ?? 16}rpx`,
}))
const swiperStyle = computed(() => ({
  height: `${props.height ?? 300}rpx`,
  borderRadius: `${props.radius ?? 16}rpx`,
}))

function onChange(event: { detail?: { current?: number } }): void {
  const next = event?.detail?.current
  if (typeof next === 'number') current.value = next
}
function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-banner-carousel {
  position: relative;
  width: 100%;
  overflow: hidden;
}
.lowcode-banner-carousel__swiper {
  width: 100%;
  overflow: hidden;
}
.lowcode-banner-carousel__img {
  width: 100%;
  height: 100%;
  display: block;
  background: var(--feige-surface-muted);
}
.lowcode-banner-carousel__dots {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 16rpx;
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: center;
  gap: 12rpx;
}
.lowcode-banner-carousel__dot {
  width: 12rpx;
  height: 12rpx;
  border-radius: var(--feige-radius-full);
  background: rgba(255, 255, 255, 0.5);
  transition: width 160ms ease, background-color 160ms ease;
}
.lowcode-banner-carousel__dot.is-active {
  width: 28rpx;
  background: var(--feige-on-cta);
}
</style>
