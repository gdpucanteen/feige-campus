<template>
  <view
    class="lowcode-layout lowcode-layout--container"
    :class="`lowcode-layout--${effectiveDirection}`"
    :style="containerStyle"
  >
    <slot />
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'

/**
 * 容器组件：承载子节点的布局外壳。
 * - direction 沿用既有布局语义（vertical/horizontal/absolute），保持旧节点行为不变；
 * - padding/margin/bgColor/radius/borderWidth/borderColor/shadow 为样式配置 props，
 *   以行内样式注入容器根，未配置时回退既有 .lowcode-layout--container 默认值；
 * - 子节点由分发器经默认插槽传入，本组件不感知递归渲染与编辑器壳层。
 * 颜色/边框未显式指定时走 --feige-* 设计令牌，自动适配暗色模式。
 */
const props = defineProps<{
  direction?: string
  padding?: string
  margin?: string
  bgColor?: string
  radius?: number
  borderWidth?: number
  borderColor?: string
  shadow?: boolean
  minHeight?: number
}>()

const effectiveDirection = computed(() => props.direction || 'vertical')

const containerStyle = computed(() => {
  const style: Record<string, string> = {}
  if (props.padding) style.padding = props.padding
  if (props.margin) style.margin = props.margin
  if (props.bgColor) style.background = props.bgColor
  if (props.radius !== undefined) style['border-radius'] = `${props.radius}rpx`
  if (props.borderWidth !== undefined && props.borderWidth > 0) {
    style.border = `${props.borderWidth}rpx solid ${props.borderColor || 'var(--feige-border)'}`
  }
  if (props.shadow) style['box-shadow'] = 'var(--feige-shadow-hover)'
  if (props.minHeight !== undefined && props.minHeight > 0) style['min-height'] = `${props.minHeight}rpx`
  return style
})
</script>
