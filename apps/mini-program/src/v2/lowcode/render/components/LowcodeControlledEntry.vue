<template>
  <view class="lowcode-controlled-entry" :class="`lowcode-controlled-entry--${variant}`">
    <text v-if="hint" class="lowcode-controlled-entry__hint">{{ hint }}</text>
    <text class="lowcode-controlled-entry__label">{{ label }}</text>
  </view>
</template>
<script setup lang="ts">
withDefaults(defineProps<{ variant: 'login' | 'signup' | 'purchase'; label: string; hint?: string }>(), { hint: '' })
</script>
<style>
.lowcode-controlled-entry { display: flex; flex-direction: column; gap: 8rpx; align-items: center; justify-content: center; min-height: 72rpx; padding: 16rpx 24rpx; border-radius: 12rpx; background: #1677ff; color: #fff; text-align: center; }
.lowcode-controlled-entry--login { background: #f0f6ff; color: #1677ff; }
.lowcode-controlled-entry--purchase { background: #ff6b35; }
.lowcode-controlled-entry__hint { font-size: calc(22rpx * var(--feige-font-scale, 1)); opacity: .82; }
.lowcode-controlled-entry__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; }
</style>