<template>
  <view class="lowcode-divider" :class="`lowcode-divider--${orientation}`" :style="dividerStyle" />
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed } from 'vue'

/**
 * 分割线：orientation 决定水平/垂直。
 * 新增 color/thickness/dashed/margin 为可选样式配置；未配置时不注入行内样式，
 * 完全回退既有 .lowcode-divider--horizontal/vertical 默认（1rpx var(--feige-border)），旧节点行为不变。
 * 颜色未指定时走 --feige-border 设计令牌，暗色模式自动适配。
 */
const props = defineProps<{
  orientation: string
  color?: string
  thickness?: number
  dashed?: boolean
  margin?: string
  /** 内嵌开关：水平线左右缩进 / 垂直线上下缩进（固定 48rpx）。 */
  inset?: boolean
}>()

const dividerStyle = computed(() => {
  const style: Record<string, string> = {}
  const hasVisual = props.color !== undefined || props.thickness !== undefined || props.dashed === true
  if (hasVisual) {
    const color = props.color || 'var(--feige-border)'
    const thickness = props.thickness ?? 1
    const line = `${rpxLength(thickness)} ${props.dashed ? 'dashed' : 'solid'} ${color}`
    if (props.orientation === 'vertical') {
      style.width = `${rpxLength(thickness)}`
      style.borderLeft = line
    } else {
      style.height = `${rpxLength(thickness)}`
      style.borderTop = line
    }
  }
  if (props.margin) style.margin = props.margin
  if (props.inset) {
    style.margin = props.orientation === 'vertical' ? `${rpxLength(48)} 0` : `0 ${rpxLength(48)}`
  }
  return style
})
</script>

<style>
.lowcode-divider--horizontal {
  width: 100%;
  height: 1rpx;
  background: var(--feige-border);
}
.lowcode-divider--vertical {
  width: 1rpx;
  height: 100%;
  background: var(--feige-border);
}
</style>
