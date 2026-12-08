<template>
  <view class="lowcode-data-card" :style="rootStyle">
    <text class="lowcode-data-card__title">{{ title }}</text>
    <text v-if="subtitle" class="lowcode-data-card__subtitle">{{ subtitle }}</text>
    <text v-if="meta" class="lowcode-data-card__meta">{{ meta }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed } from 'vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
const props = defineProps<{
  padded?: boolean
  data?: Record<string, unknown>
  bgColor?: string
  borderColor?: string
  borderWidth?: number
  radius?: number
  surfaceStyle?: Record<string, string>
}>()
const data = computed(() => props.data ?? {})
const text = (key: string): string => { const value = data.value[key]; return typeof value === 'string' || typeof value === 'number' ? String(value) : '' }
const title = computed(() => text('title') || text('name') || t('mini.lowcode.dataCard'))
const subtitle = computed(() => text('description') || text('content'))
const meta = computed(() => text('status') || text('date'))
const rootStyle = computed(() => ({
  ...(props.bgColor ? { backgroundColor: props.bgColor } : {}),
  ...(props.radius !== undefined ? { borderRadius: `${rpxLength(props.radius)}` } : {}),
  ...(props.borderWidth !== undefined && props.borderWidth > 0 && props.borderColor !== undefined
    ? { border: `${rpxLength(props.borderWidth)} solid ${props.borderColor}` }
    : {}),
  ...(props.surfaceStyle ?? {}),
}))
</script>

<style>
.lowcode-data-card { display: flex; flex-direction: column; gap: 16rpx; padding: var(--feige-card-pad); border-radius: var(--feige-radius-md); background: var(--feige-surface); }
.lowcode-data-card__title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-data-card__subtitle { color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.lowcode-data-card__meta { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>