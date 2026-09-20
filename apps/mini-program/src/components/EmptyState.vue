<template>
  <view class="empty-state" :class="[`empty-state--${size}`]">
    <view class="empty-state__medallion">
      <!-- 传了 emoji 就照旧渲染（调用方覆盖），否则用矢量图标：跨机型一致、暗色自动反色 -->
      <text v-if="icon" class="empty-state__icon">{{ icon }}</text>
      <view v-else :class="['fi', size === 'small' ? 'fi--lg' : 'fi--xl', iconClass]" />
    </view>
    <text class="empty-state__text">{{ text || t('暂无数据') }}</text>
    <text v-if="hint" class="empty-state__hint">{{ hint }}</text>
    <view
      v-if="actionText"
      class="empty-state__action t-press accent-gradient"
      hover-class="h-pill"
      :hover-start-time="0"
      :hover-stay-time="80"
      @tap="$emit('action')"
    >
      <text>{{ actionText }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const props = withDefaults(defineProps<{
  icon?: string
  text?: string
  hint?: string
  actionText?: string
  type?: 'default' | 'post' | 'comment' | 'message' | 'notification' | 'search' | 'follow' | 'collect' | 'user' | 'plate' | 'topic'
  size?: 'normal' | 'small'
}>(), {
  type: 'default',
  size: 'normal',
})

defineEmits(['action'])

const iconClasses: Record<string, string> = {
  default: 'fi-inbox',
  post: 'fi-pen',
  comment: 'fi-comment',
  message: 'fi-comment',
  notification: 'fi-bell',
  search: 'fi-search',
  follow: 'fi-users',
  collect: 'fi-bookmark',
  user: 'fi-users',
  plate: 'fi-grid',
  topic: 'fi-label',
}

const iconClass = computed(() => iconClasses[props.type] || 'fi-inbox')
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.empty-state {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 120rpx 48rpx;
  animation: fadeInUp var(--dur-enter) var(--ease-out-quint) both;

  &--small { padding: 60rpx 32rpx; }

  /* 图标外的柔光盘: 空态最大的视觉块，不能只是一个悬空的字符 */
  &__medallion {
    width: 152rpx; height: 152rpx; border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    background: radial-gradient(circle at 50% 38%, var(--bg-fill), transparent 76%);
    color: var(--text-disabled);
  }
  &--small &__medallion { width: 104rpx; height: 104rpx; }

  &__icon { font-size: var(--fs-80); }
  &__text {
    font-size: var(--font-md); color: var(--text-secondary);
    margin-top: 20rpx; text-align: center; letter-spacing: -0.2rpx;
  }
  &__hint {
    font-size: var(--font-sm); color: var(--text-tertiary);
    margin-top: 10rpx; text-align: center; line-height: 1.5;
  }
  &__action {
    margin-top: 36rpx; padding: 20rpx 56rpx;
    color: var(--accent-contrast); border-radius: var(--radius-full);
    font-size: var(--font-md); font-weight: 600; letter-spacing: -0.2rpx;
    box-shadow: 0 6rpx 20rpx -6rpx var(--accent-glow);
  }
}

.empty-state--small {
  .empty-state__icon { font-size: var(--fs-56); }
  .empty-state__text { font-size: var(--font-sm); margin-top: 12rpx; }
  .empty-state__action { margin-top: 24rpx; padding: 14rpx 40rpx; font-size: var(--font-sm); }
}
</style>
