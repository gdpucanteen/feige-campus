<template>
  <view class="empty-state" :class="[`empty-state--${size}`]">
    <text class="empty-state__icon">{{ icon || defaultIcon }}</text>
    <text class="empty-state__text">{{ text || t('暂无数据') }}</text>
    <text v-if="hint" class="empty-state__hint">{{ hint }}</text>
    <view v-if="actionText" class="empty-state__action" @tap="$emit('action')">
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
  type?: 'default' | 'post' | 'comment' | 'message' | 'notification' | 'search' | 'follow' | 'collect'
  size?: 'normal' | 'small'
}>(), {
  type: 'default',
  size: 'normal',
})

defineEmits(['action'])

const defaultIcons: Record<string, string> = {
  default: '📭',
  post: '📝',
  comment: '💬',
  message: '📬',
  notification: '🔔',
  search: '🔍',
  follow: '👥',
  collect: '🔖',
}

const defaultIcon = computed(() => defaultIcons[props.type] || '📭')
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.empty-state {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 120rpx 0;

  &--small { padding: 60rpx 0; }

  &__icon { font-size: 80rpx; }
  &__text { font-size: 28rpx; color: var(--text-tertiary); margin-top: 16rpx; }
  &__hint { font-size: 24rpx; color: var(--text-disabled); margin-top: 8rpx; }
  &__action {
    margin-top: 24rpx; padding: 16rpx 48rpx;
    background: var(--accent); color: var(--accent-contrast); border-radius: var(--radius-full); font-size: 26rpx;
  }
}

.empty-state--small {
  .empty-state__icon { font-size: 56rpx; }
  .empty-state__text { font-size: 24rpx; }
}
</style>
