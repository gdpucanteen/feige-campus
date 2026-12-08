<template>
  <view class="lowcode-topic-chip" :style="chipStyle" hover-class="lowcode-topic-chip--hover" @tap.stop="onTap">
    <text class="lowcode-topic-chip__name" :style="nameStyle"># {{ name }}</text>
    <text v-if="count !== undefined" class="lowcode-topic-chip__count" :style="countStyle">{{ count }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 话题标签：#话题名 + 可选内容数。
 * 背景色/文字颜色/圆角/内边距/字号均可由 props 覆盖。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId。
 */
import { computed, type CSSProperties } from 'vue'

const props = defineProps<{
  name: string
  count?: number
  // 样式覆盖
  bgColor?: string
  textColor?: string
  radius?: number
  padding?: number
  fontSize?: number
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const chipStyle = computed<CSSProperties>(() => ({
  backgroundColor: props.bgColor || 'var(--feige-surface-muted)',
  color: props.textColor || 'var(--feige-text)',
  borderRadius: props.radius !== undefined ? `${rpxLength(props.radius)}` : 'var(--feige-radius-full)',
  padding: props.padding !== undefined ? `${rpxLength(props.padding)} ${rpxLength(24)}` : `${rpxLength(8)} ${rpxLength(24)}`,
}))
/** 名称行内字号：覆盖 __name class 固定 24rpx（否则编辑器改字号被 class 吃掉=假能力）。 */
const nameStyle = computed<CSSProperties>(() => ({
  fontSize: props.fontSize !== undefined ? rpxLength(props.fontSize, true) : rpxLength(24, true),
}))
/** 计数行内：随主字号等比小一档；颜色继承容器（textColor 已注入 chipStyle）。 */
const countStyle = computed<CSSProperties>(() => ({
  fontSize: props.fontSize !== undefined ? rpxLength(Math.max(16, Math.round(props.fontSize * 0.9)), true) : rpxLength(24, true),
}))

function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-topic-chip {
  display: inline-flex;
  flex-direction: row;
  align-items: center;
  max-width: 100%;
  min-width: 0;
  gap: 8rpx;
}
.lowcode-topic-chip--hover { opacity: 0.85; }
.lowcode-topic-chip__name {
  font-weight: 600;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lowcode-topic-chip__count {
  color: var(--feige-text-tertiary);
}
</style>
