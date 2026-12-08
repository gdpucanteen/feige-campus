<template>
  <view class="lowcode-price-tag" :style="rootStyle">
    <text class="lowcode-price-tag__symbol" :style="symbolStyle">¥</text>
    <text class="lowcode-price-tag__price" :style="priceStyle">{{ price }}</text>
    <text v-if="originalPrice !== undefined" class="lowcode-price-tag__original" :style="originalStyle">¥{{ originalPrice }}</text>
    <text v-if="unit" class="lowcode-price-tag__unit" :style="unitStyle">/{{ unit }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 价格标签：当前价 + 可选划线价 + 单位。
 * 价格颜色/字号/字重、划线价颜色、背景色/圆角均可由 props 覆盖。
 */
import { computed } from 'vue'

const props = defineProps<{
  price: number
  originalPrice?: number
  unit?: string
  // 样式覆盖
  priceColor?: string
  priceSize?: number
  priceWeight?: number
  originalPriceColor?: string
  bgColor?: string
  radius?: number
}>()

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'transparent',
  borderRadius: props.radius !== undefined ? `${rpxLength(props.radius)}` : '0',
}))
const priceStyle = computed(() => ({
  color: props.priceColor || 'var(--feige-danger-text)',
  fontSize: `calc(${rpxLength(props.priceSize ?? 48)} * var(--feige-font-scale, 1))`,
  fontWeight: props.priceWeight ?? 700,
}))
const symbolStyle = computed(() => ({
  color: props.priceColor || 'var(--feige-danger-text)',
  fontSize: `calc(${rpxLength((props.priceSize ?? 48) * 0.5)} * var(--feige-font-scale, 1))`,
  fontWeight: props.priceWeight ?? 700,
}))
const originalStyle = computed(() => ({
  color: props.originalPriceColor || 'var(--feige-text-tertiary)',
}))
const unitStyle = computed(() => ({
  color: props.originalPriceColor || 'var(--feige-text-tertiary)',
}))
</script>

<style>
.lowcode-price-tag {
  display: inline-flex;
  flex-direction: row;
  align-items: baseline;
  gap: 4rpx;
  padding: 4rpx 0;
}
.lowcode-price-tag__symbol {
  line-height: 1;
}
.lowcode-price-tag__price {
  line-height: 1;
  font-variant-numeric: tabular-nums;
}
.lowcode-price-tag__original {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  text-decoration: line-through;
  margin-left: 8rpx;
}
.lowcode-price-tag__unit {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}
</style>
