<template>
  <view class="lowcode-status-pill" :class="`lowcode-status-pill--${tone}`" :style="pillStyle">
    <text class="lowcode-status-pill__text">{{ text }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 状态胶囊：语义色（success/warning/danger/info/neutral）决定默认配色，
 * 背景色/文字颜色/圆角/字号/内边距均可由 props 覆盖。
 * 所有默认色值走 --feige-* 设计令牌（暗色自动适配）。
 */
import { computed } from 'vue'

const props = defineProps<{
  text: string
  tone?: string
  // 样式覆盖
  bgColor?: string
  textColor?: string
  radius?: number
  fontSize?: number
  padding?: number
}>()

const tone = computed(() => {
  const t = props.tone || 'neutral'
  return ['success', 'warning', 'danger', 'info', 'neutral'].includes(t) ? t : 'neutral'
})

const pillStyle = computed(() => ({
  backgroundColor: props.bgColor || TONE_BG[tone.value],
  color: props.textColor || TONE_TEXT[tone.value],
  borderRadius: props.radius !== undefined ? `${rpxLength(props.radius)}` : 'var(--feige-radius-full)',
  fontSize: `calc(${rpxLength(props.fontSize ?? 22)} * var(--feige-font-scale, 1))`,
  padding: props.padding !== undefined ? `${rpxLength(props.padding)} ${rpxLength(20)}` : `${rpxLength(6)} ${rpxLength(20)}`,
}))

const TONE_BG: Record<string, string> = {
  success: 'var(--feige-success-bg)',
  warning: 'var(--feige-warning-bg)',
  danger: 'var(--feige-danger-bg)',
  info: 'var(--feige-info-bg)',
  neutral: 'var(--feige-surface-muted)',
}
const TONE_TEXT: Record<string, string> = {
  success: 'var(--feige-success-text)',
  warning: 'var(--feige-warning)',
  danger: 'var(--feige-danger-text)',
  info: 'var(--feige-info-text)',
  neutral: 'var(--feige-text-secondary)',
}
</script>

<style>
.lowcode-status-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  align-self: flex-start;
}
.lowcode-status-pill__text {
  font-weight: 600;
  line-height: 1.2;
}
</style>
