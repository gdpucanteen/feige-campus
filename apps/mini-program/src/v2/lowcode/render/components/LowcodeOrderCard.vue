<template>
  <view class="lowcode-order-card" :style="rootStyle" hover-class="lowcode-order-card--hover" @tap.stop="onTap">
    <view class="lowcode-order-card__header">
      <text class="lowcode-order-card__no">{{ orderNo }}</text>
      <text class="lowcode-order-card__status" :style="statusStyle">{{ status }}</text>
    </view>
    <text class="lowcode-order-card__title">{{ productTitle }}</text>
    <view class="lowcode-order-card__footer">
      <text class="lowcode-order-card__price" :style="priceStyle">¥{{ price }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 订单卡片：订单号 + 状态标签 + 商品标题 + 价格。
 * 状态颜色/价格颜色可由 props 覆盖；缺省走 --feige-* 设计令牌（暗色自动适配）。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId。
 */
import { computed } from 'vue'

const props = defineProps<{
  orderNo: string
  status: string
  productTitle: string
  price: number
  // 样式覆盖
  statusColor?: string
  statusBgColor?: string
  statusRadius?: number
  priceColor?: string
  priceSize?: number
  bgColor?: string
  padding?: number
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-surface)',
  padding: props.padding !== undefined ? `${props.padding}rpx` : '24rpx',
  borderRadius: 'var(--feige-radius-md)',
}))
const statusStyle = computed(() => ({
  color: props.statusColor || 'var(--feige-info)',
  backgroundColor: props.statusBgColor || 'var(--feige-info-bg)',
  borderRadius: `${props.statusRadius ?? 8}rpx`,
}))
const priceStyle = computed(() => ({
  color: props.priceColor || 'var(--feige-danger)',
  fontSize: `calc(${props.priceSize ?? 36}rpx * var(--feige-font-scale, 1))`,
}))

function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-order-card {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
}
.lowcode-order-card--hover { opacity: 0.85; }
.lowcode-order-card__header {
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}
.lowcode-order-card__no {
  flex: 1;
  min-width: 0;
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.lowcode-order-card__status {
  flex-shrink: 0;
  padding: 4rpx 16rpx;
  font-size: calc(22rpx * var(--feige-font-scale, 1));
  font-weight: 600;
}
.lowcode-order-card__title {
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  color: var(--feige-text);
  line-height: 1.4;
  word-break: break-word;
}
.lowcode-order-card__footer {
  display: flex;
  flex-direction: row;
  justify-content: flex-end;
}
.lowcode-order-card__price {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
</style>
