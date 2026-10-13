<template>
  <view class="lowcode-product-info">
    <text class="lowcode-product-info__title">{{ title }}</text>
    <view v-if="showSellingPoints && sellingPoints.length" class="lowcode-product-info__points">
      <text v-for="point in sellingPoints" :key="point" class="lowcode-product-info__point">{{ point }}</text>
    </view>
  </view>
</template>
<script setup lang="ts">
withDefaults(defineProps<{ title: string; sellingPoints?: string[]; showSellingPoints?: boolean; titleLines?: number }>(), { sellingPoints: () => [], showSellingPoints: true, titleLines: 2 })
</script>
<style>
.lowcode-product-info { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-product-info__title { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-product-info__points { display: flex; flex-wrap: wrap; gap: 8rpx; }
.lowcode-product-info__point { padding: 6rpx 12rpx; border-radius: var(--feige-radius-sm); background: var(--feige-surface-muted); color: var(--feige-text-secondary); font-size: calc(22rpx * var(--feige-font-scale, 1)); }
</style>