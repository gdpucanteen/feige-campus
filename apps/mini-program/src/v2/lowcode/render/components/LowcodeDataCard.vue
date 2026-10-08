<template>
  <view class="lowcode-data-card">
    <text class="lowcode-data-card__title">{{ title }}</text>
    <text v-if="subtitle" class="lowcode-data-card__subtitle">{{ subtitle }}</text>
    <text v-if="meta" class="lowcode-data-card__meta">{{ meta }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ padded?: boolean; data?: Record<string, unknown> }>()
const data = computed(() => props.data ?? {})
const text = (key: string): string => { const value = data.value[key]; return typeof value === 'string' || typeof value === 'number' ? String(value) : '' }
const title = computed(() => text('title') || text('name') || '数据卡片')
const subtitle = computed(() => text('description') || text('content'))
const meta = computed(() => text('status') || text('date'))
</script>

<style>
.lowcode-data-card { display: flex; flex-direction: column; gap: 8rpx; padding: 20rpx; border-radius: 16rpx; background: #fff; }
.lowcode-data-card__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; }
.lowcode-data-card__subtitle, .lowcode-data-card__meta { color: #606266; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>