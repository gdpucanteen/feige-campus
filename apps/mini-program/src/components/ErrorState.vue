<template>
  <!-- 统一错误态组件：加载失败时替代纯 toast，提供内联重试入口（P1-15） -->
  <view class="error-state" :class="[`error-state--${size}`]">
    <view class="error-state__medallion">
      <text v-if="icon" class="error-state__icon">{{ icon }}</text>
      <view v-else :class="['fi', size === 'small' ? 'fi--lg' : 'fi--xl', 'fi-alert']" />
    </view>
    <text class="error-state__text">{{ text || t('加载失败，请稍后重试') }}</text>
    <text v-if="hint" class="error-state__hint">{{ hint }}</text>
    <view
      class="error-state__retry t-press"
      :class="retrying ? 'error-state__retry--busy' : 'accent-gradient'"
      hover-class="h-pill"
      :hover-start-time="0"
      :hover-stay-time="80"
      @tap="handleRetry"
    >
      <view :class="['fi', 'fi--sm', 'fi-refresh', { 'animate-spin': retrying }]" />
      <text class="error-state__retry-text">{{ retryText || t('重试') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

withDefaults(defineProps<{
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

const emit = defineEmits(['retry'])

// 重试图标自己转起来：点击后没有即时反馈，用户就会再点一次、连点三次
const retrying = ref(false)
let timer: ReturnType<typeof setTimeout> | null = null
function handleRetry() {
  retrying.value = true
  if (timer) clearTimeout(timer)
  timer = setTimeout(() => { retrying.value = false }, 1400)
  emit('retry')
}
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.error-state {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 120rpx 48rpx;
  animation: fadeInUp var(--dur-enter) var(--ease-out-quint) both;

  &--small { padding: 60rpx 32rpx; }

  &__medallion {
    width: 152rpx; height: 152rpx; border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    background: radial-gradient(circle at 50% 38%, var(--danger-bg), transparent 76%);
    color: var(--danger);
    opacity: 0.82;
  }
  &--small &__medallion { width: 104rpx; height: 104rpx; }

  &__icon { font-size: var(--fs-80); }
  &__text {
    font-size: var(--font-md); color: var(--text-primary);
    margin-top: 20rpx; text-align: center; letter-spacing: -0.2rpx; font-weight: 500;
  }
  &__hint {
    font-size: var(--font-sm); color: var(--text-tertiary);
    margin-top: 10rpx; text-align: center; line-height: 1.5;
  }
  &__retry {
    margin-top: 36rpx; padding: 20rpx 48rpx;
    display: flex; align-items: center; gap: 12rpx;
    border-radius: var(--radius-full);
    color: var(--accent-contrast);
    box-shadow: 0 6rpx 20rpx -6rpx var(--accent-glow);
  }
  /* 重试中: 去掉渐变、只留描边，避免"转圈 + 实心"两个强调打架 */
  &__retry--busy {
    background: var(--bg-fill);
    color: var(--text-secondary);
    box-shadow: none;
  }
  &__retry-text { font-size: var(--font-md); font-weight: 600; }
}

.error-state--small {
  .error-state__icon { font-size: var(--fs-56); }
  .error-state__text { font-size: var(--font-sm); margin-top: 12rpx; }
  .error-state__retry { margin-top: 24rpx; padding: 14rpx 36rpx; }
  .error-state__retry-text { font-size: var(--font-sm); }
}
</style>
