<template>
  <view
    class="lowcode-button"
    :class="[`lowcode-button--${tone}`, `lowcode-button--${size}`, { 'lowcode-button--disabled': disabled }]"
    :style="overrideStyle"
    hover-class="lowcode-button--hover"
    :hover-stay-time="60"
    aria-role="button"
    :aria-disabled="disabled"
    @tap.stop="onPress"
  >
    <text>{{ label }}</text>
  </view>
</template>

<script setup lang="ts">
/**
 * 按钮：按压后向上抛 press(actionId)；actionId 由分发器按 node.events 供给。
 * disabled 时不抛事件也不产生按压反馈（hover-class 仍会触发，但样式类被 disabled 覆盖）。
 * 注意 @tap.stop：防止冒泡到 LowcodeNode root 造成重复 action。
 *
 * 节点级文字样式透传：编辑器在 node.style 里改的字号/字重/颜色/对齐，
 * 以行内样式覆盖本组件的 class 默认值（行内 > class），否则 primary 按钮的
 * color:#fff 与 .lowcode-button 的固定字号会吃掉编辑器的设置——改了看不见。
 */
import { computed, type CSSProperties } from 'vue'

const props = defineProps<{
  label: string
  size: string
  tone: string
  disabled?: boolean
  actionId?: string
  fontSize?: number
  fontWeight?: string
  textColor?: string
  textAlign?: string
  /** 节点 style.borderRadius 透传（rpx）：此前 pill 圆角写死 full，节点改圆角只作用于包裹层——按钮圆角假能力。 */
  radius?: number
}>()

const emit = defineEmits<{
  (e: 'press', actionId: string): void
}>()

const overrideStyle = computed<CSSProperties>(() => {
  const style: CSSProperties = {}
  if (props.fontSize !== undefined) style.fontSize = `calc(${props.fontSize}rpx * var(--feige-font-scale, 1))`
  if (props.fontWeight) style.fontWeight = props.fontWeight
  if (props.textColor) style.color = props.textColor
  if (props.textAlign) style.textAlign = props.textAlign as CSSProperties['textAlign']
  if (props.radius !== undefined && Number.isFinite(props.radius)) style.borderRadius = `${props.radius}rpx`
  return style
})

function onPress(): void {
  if (props.disabled) return
  if (props.actionId) emit('press', props.actionId)
}
</script>

<style>
.lowcode-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--feige-radius-full);
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  line-height: 1;
}
.lowcode-button--small {
  height: 56rpx;
  padding: 0 20rpx;
}
.lowcode-button--medium {
  height: 72rpx;
  padding: 0 32rpx;
}
.lowcode-button--large {
  height: 88rpx;
  padding: 0 48rpx;
  font-size: calc(32rpx * var(--feige-font-scale, 1));
}
.lowcode-button--primary {
  background: var(--feige-cta);
  color: var(--feige-on-cta);
}
.lowcode-button--secondary {
  /* 次级按钮不再用 surface-muted 灰块：透明底 + 描边，深浅两套主题都与页面同语言。 */
  background: transparent;
  color: var(--feige-text);
  border: 1rpx solid var(--feige-border-strong);
}
.lowcode-button--ghost {
  background: transparent;
  color: var(--feige-text);
  border: 1rpx solid var(--feige-border);
}
.lowcode-button--danger {
  background: var(--feige-danger);
  color: var(--feige-on-cta);
}
.lowcode-button--hover {
  opacity: 0.82;
}
.lowcode-button--disabled {
  opacity: 0.45;
}
</style>
