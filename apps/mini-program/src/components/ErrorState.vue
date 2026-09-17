<template>
  <!-- 统一错误态组件：加载失败时替代纯 toast，提供内联重试入口（P1-15） -->
  <view class="error-state" :class="[`error-state--${size}`]">
    <text class="error-state__icon">{{ defaultIcon }}</text>
    <text class="error-state__text">{{ text || t('加载失败，请稍后重试') }}</text>
    <text v-if="hint" class="error-state__hint">{{ hint }}</text>
    <view class="error-state__retry" @tap="$emit('retry')">
      <text class="error-state__retry-icon">⟳</text>
      <text class="error-state__retry-text">{{ retryText || t('重试') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const props = withDefaults(defineProps<{
  /** 错误文案（为空时用默认文案） */
  text?: string
  /** 次级提示（如"请检查网络连接"） */
  hint?: string
  /** 重试按钮文案（为空时用默认"重试"） */
  retryText?: string
  /** 自定义图标（emoji） */
  icon?: string
  /** 尺寸：normal 全页占位 / small 区块内嵌 */
  size?: 'normal' | 'small'
}>(), {
  size: 'normal',
})

defineEmits(['retry'])

const defaultIcon = computed(() => props.icon || '⚠️')
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.error-state {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 120rpx 0;

  &--small { padding: 60rpx 0; }

  &__icon { font-size: 80rpx; }
  &__text { font-size: 28rpx; color: var(--text-secondary); margin-top: 16rpx; }
  &__hint { font-size: 24rpx; color: var(--text-disabled); margin-top: 8rpx; }
  &__retry {
    margin-top: 32rpx; padding: 16rpx 56rpx;
    display: flex; align-items: center; gap: 8rpx;
    background: var(--accent); border-radius: var(--radius-full);
    box-shadow: var(--shadow-sm);
  }
  &__retry-icon { font-size: 26rpx; color: var(--accent-contrast); }
  &__retry-text { font-size: 26rpx; color: var(--accent-contrast); font-weight: 500; }
}

.error-state--small {
  .error-state__icon { font-size: 56rpx; }
  .error-state__text { font-size: 24rpx; }
  .error-state__retry { margin-top: 24rpx; padding: 12rpx 40rpx; }
}
</style>
