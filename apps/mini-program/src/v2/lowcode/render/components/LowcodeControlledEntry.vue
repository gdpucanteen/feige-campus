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
.lowcode-controlled-entry { display: flex; flex-direction: column; gap: 8rpx; align-items: center; justify-content: center; min-height: 72rpx; padding: 16rpx 24rpx; border-radius: var(--feige-radius-md); background: var(--feige-cta); color: #ffffff; text-align: center; }
.lowcode-controlled-entry--login { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
.lowcode-controlled-entry--purchase { background: var(--feige-cta); color: #ffffff; }
.lowcode-controlled-entry__hint { font-size: calc(22rpx * var(--feige-font-scale, 1)); opacity: .82; }
.lowcode-controlled-entry__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
</style>