<template>
  <view class="lowcode-stats-row" :class="`lowcode-stats-row--${layout}`" :style="rootStyle">
    <view v-for="(item, index) in normalizedStats" :key="String(index)" class="lowcode-stats-row__item">
      <text class="lowcode-stats-row__value" :style="valueStyle">{{ item.value }}</text>
      <text class="lowcode-stats-row__label" :style="labelStyle">{{ item.label }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 数据统计行：横向/纵向排列的一组数字+标签。
 * 数字字号/颜色/字重、标签颜色/字号、布局方向均可由 props 覆盖。
 */
import { computed } from 'vue'

interface StatItem { value: string; label: string }

const props = defineProps<{
  stats?: StatItem[]
  // 样式覆盖
  layout?: string
  valueSize?: number
  valueColor?: string
  valueWeight?: number
  labelColor?: string
  labelSize?: number
  bgColor?: string
  padding?: number
}>()

const layout = computed(() => (props.layout === 'vertical' ? 'vertical' : 'horizontal'))
const normalizedStats = computed<StatItem[]>(() =>
  (props.stats ?? [])
    .filter((item) => item && typeof item === 'object')
    .map((item) => ({
      value: typeof item.value === 'string' ? item.value : String(item.value ?? ''),
      label: typeof item.label === 'string' ? item.label : String(item.label ?? ''),
    })))

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'transparent',
  padding: props.padding !== undefined ? `${rpxLength(props.padding)}` : '0',
}))
const valueStyle = computed(() => ({
  color: props.valueColor || 'var(--feige-text)',
  fontSize: `calc(${rpxLength(props.valueSize ?? 40)} * var(--feige-font-scale, 1))`,
  fontWeight: props.valueWeight ?? 700,
}))
const labelStyle = computed(() => ({
  color: props.labelColor || 'var(--feige-text-secondary)',
  fontSize: `calc(${rpxLength(props.labelSize ?? 22)} * var(--feige-font-scale, 1))`,
}))
</script>

<style>
.lowcode-stats-row {
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: space-around;
  gap: 24rpx;
}
.lowcode-stats-row--vertical {
  flex-direction: column;
  justify-content: flex-start;
}
.lowcode-stats-row__item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4rpx;
}
.lowcode-stats-row--vertical .lowcode-stats-row__item {
  align-items: flex-start;
}
.lowcode-stats-row__value {
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}
.lowcode-stats-row__label {
  line-height: 1.2;
}
</style>
