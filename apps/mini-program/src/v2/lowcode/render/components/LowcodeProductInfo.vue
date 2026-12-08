<template>
  <view class="lowcode-product-info">
    <text class="lowcode-product-info__title" :style="titleStyle">{{ title }}</text>
    <view v-if="showSellingPoints && sellingPoints.length" class="lowcode-product-info__points">
      <text v-for="point in sellingPoints" :key="point" class="lowcode-product-info__point">{{ point }}</text>
    </view>
  </view>
</template>
<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 商品信息：主标题（行数截断）+ 可选卖点标签。
 * 标题字号/颜色可经 titleSize/titleColor 覆盖（否则 class 固定值会吃掉自定义=假能力）。
 */
import { computed, type CSSProperties } from 'vue'

const props = withDefaults(
  defineProps<{
    title: string
    sellingPoints?: string[]
    showSellingPoints?: boolean
    titleLines?: number
    // 样式覆盖
    titleSize?: number
    titleColor?: string
  }>(),
  { sellingPoints: () => [], showSellingPoints: true, titleLines: 2 },
)

const titleStyle = computed<CSSProperties>(() => ({
  fontSize: props.titleSize !== undefined ? `calc(${rpxLength(props.titleSize)} * var(--feige-font-scale, 1))` : rpxLength(36, true),
  color: props.titleColor || 'var(--feige-text)',
  display: '-webkit-box',
  WebkitLineClamp: props.titleLines ?? 2,
  WebkitBoxOrient: 'vertical',
  overflow: 'hidden',
}))
</script>
<style>
.lowcode-product-info { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-product-info__title { font-weight: 700; word-break: break-word; }
.lowcode-product-info__points { display: flex; flex-wrap: wrap; gap: 8rpx; }
.lowcode-product-info__point { padding: 6rpx 12rpx; border-radius: var(--feige-radius-sm); background: var(--feige-surface-muted); color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>
