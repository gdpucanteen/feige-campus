<template>
  <view class="lowcode-divider" :class="`lowcode-divider--${orientation}`" :style="dividerStyle" />
</template>

<script setup lang="ts">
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
}>()

const dividerStyle = computed(() => {
  const style: Record<string, string> = {}
  const hasVisual = props.color !== undefined || props.thickness !== undefined || props.dashed === true
  if (hasVisual) {
    const color = props.color || 'var(--feige-border)'
    const thickness = props.thickness ?? 1
    const line = `${thickness}rpx ${props.dashed ? 'dashed' : 'solid'} ${color}`
    if (props.orientation === 'vertical') {
      style.width = `${thickness}rpx`
      style.borderLeft = line
    } else {
      style.height = `${thickness}rpx`
      style.borderTop = line
    }
  }
  if (props.margin) style.margin = props.margin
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
