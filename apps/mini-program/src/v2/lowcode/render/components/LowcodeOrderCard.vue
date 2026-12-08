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
import { rpxLength } from '../normalize-style'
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
  /** 节点 style 的边框/圆角落到真实卡面，而不是只落在被卡片盖住的外层。 */
  borderColor?: string
  borderWidth?: number
  radius?: number
  padding?: number
  surfaceStyle?: Record<string, string>
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-surface)',
  padding: props.padding !== undefined ? `${rpxLength(props.padding)}` : rpxLength(24),
  borderRadius: props.radius !== undefined ? `${rpxLength(props.radius)}` : 'var(--feige-radius-md)',
  ...(props.borderWidth !== undefined && props.borderWidth > 0 && props.borderColor !== undefined
    ? { border: `${rpxLength(props.borderWidth)} solid ${props.borderColor}` }
    : {}),
  ...(props.surfaceStyle ?? {}),
}))
const statusStyle = computed(() => ({
  color: props.statusColor || 'var(--feige-info-text)',
  backgroundColor: props.statusBgColor || 'var(--feige-info-bg)',
  borderRadius: `${rpxLength(props.statusRadius ?? 8)}`,
}))
const priceStyle = computed(() => ({
  color: props.priceColor || 'var(--feige-danger-text)',
  fontSize: `calc(${rpxLength(props.priceSize ?? 36)} * var(--feige-font-scale, 1))`,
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
  font-size: calc(24rpx * var(--feige-font-scale, 1));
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
