<template>
  <view class="toast-container">
    <view
      v-for="toast in toasts"
      :key="toast.id"
      :class="['toast-item', { 'toast-item--show': toast.visible, 'toast-item--hide': !toast.visible }]"
      :style="{ borderColor: typeColors[toast.type] }"
      @tap="remove(toast.id)"
    >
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
  background: #fff;
  border-left: 6rpx solid #4f46e5;
  border-radius: 12rpx;
  padding: 20rpx 28rpx;
  box-shadow: 0 4rpx 16rpx rgba(0, 0, 0, 0.12);
  pointer-events: auto;
  transition: all 0.3s ease;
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
  font-size: 32rpx;
  font-weight: 700;
  flex-shrink: 0;
}
.toast-item__msg {
  font-size: 26rpx;
  color: #333;
  flex: 1;
}

@media (prefers-color-scheme: dark) {
  .toast-item {
    background: #1e1e1e;
    box-shadow: 0 4rpx 16rpx rgba(0, 0, 0, 0.4);
  }
  .toast-item__msg {
    color: #ccc;
  }
}
</style>
