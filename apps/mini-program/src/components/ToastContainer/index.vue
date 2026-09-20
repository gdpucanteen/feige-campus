<template>
  <view class="toast-container">
    <view
      v-for="toast in toasts"
      :key="toast.id"
      :class="['toast-item', { 'toast-item--show': toast.visible, 'toast-item--hide': !toast.visible }]" class="t-press"
      :style="{ borderColor: typeColors[toast.type] }"
      hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="remove(toast.id)">
      <text class="toast-item__icon" :style="{ color: typeColors[toast.type] }">{{ typeIcons[toast.type] }}</text>
      <text class="toast-item__msg">{{ toast.message }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useToast } from '@/composables/useToast'

const { toasts, typeIcons, typeColors, remove } = useToast()
</script>

<style lang="scss">
/* UI 升级 2026-09: token 化 + 玻璃质感 toast；暗色由变量通道自动适配 */
.toast-container {
  position: fixed;
  top: 120rpx;
  left: 50%;
  transform: translateX(-50%);
  z-index: 9999;
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  pointer-events: none;
  max-width: 600rpx;
}
.toast-item {
  display: flex;
  align-items: center;
  gap: 12rpx;
  background: var(--bg-glass);
  border: 1rpx solid var(--glass-border);
  border-left: 6rpx solid var(--accent);
  border-radius: var(--radius-lg);
  padding: 20rpx 28rpx;
  box-shadow: var(--shadow-lg);
  pointer-events: auto;
  transition: all 0.3s var(--ease-default);

  @supports (backdrop-filter: blur(1px)) {
    backdrop-filter: blur(40rpx) saturate(180%);
    -webkit-backdrop-filter: blur(40rpx) saturate(180%);
  }
}
.toast-item--show {
  opacity: 1;
  transform: translateX(0);
}
.toast-item--hide {
  opacity: 0;
  transform: translateX(100rpx);
}
.toast-item__icon {
  font-size: var(--fs-32);
  font-weight: 700;
  flex-shrink: 0;
}
.toast-item__msg {
  font-size: var(--fs-26);
  color: var(--text-primary);
  flex: 1;
}
</style>
