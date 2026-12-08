<template>
  <text class="lowcode-badge" :class="`lowcode-badge--${tone}`" :style="overrideStyle">{{ text }}</text>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'

/** 标签：tone 决定语义配色；节点级 style.fontSize 以行内样式覆盖 class 默认字号。 */
const props = defineProps<{
  text: string
  tone: string
  fontSize?: number
}>()

const overrideStyle = computed<CSSProperties>(() =>
  props.fontSize !== undefined
    ? { fontSize: `calc(${rpxLength(props.fontSize)} * var(--feige-font-scale, 1))` }
    : {},
)
</script>

<style>
.lowcode-badge {
  display: inline-flex;
  align-items: center;
  padding: 2rpx 12rpx;
  border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  line-height: 1.5;
}
.lowcode-badge--neutral {
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
.lowcode-badge--primary {
  background: var(--feige-primary-soft);
  color: var(--feige-primary);
}
.lowcode-badge--success {
  background: var(--feige-success-bg);
  color: var(--feige-success-text);
}
.lowcode-badge--warning {
  background: var(--feige-warning-bg);
  color: var(--feige-warning);
}
.lowcode-badge--danger {
  background: var(--feige-danger-bg);
  color: var(--feige-danger-text);
}
</style>
