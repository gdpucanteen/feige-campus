<template>
  <view
    class="lowcode-button"
    :class="[`lowcode-button--${tone}`, `lowcode-button--${size}`, {
      'lowcode-button--disabled': disabled,
      'lowcode-button--block': block,
      'lowcode-button--pressed': pressed,
      'lowcode-button--loading': loading,
    }]"
    :style="overrideStyle"
    hover-class="lowcode-button--hover"
    :hover-stay-time="60"
    role="button"
    :tabindex="disabled || loading ? -1 : 0"
    aria-role="button"
    :aria-disabled="disabled || loading"
    :aria-busy="loading ? 'true' : 'false'"
    @touchstart.stop="onTouchStart"
    @touchend="onTouchEnd"
    @touchcancel="onTouchEnd"
    @tap.stop="onPress"
    @keydown.enter.stop.prevent="onPress"
    @keydown.space.stop.prevent="onPress"
  >
    <text v-if="loading" class="lowcode-button__spinner" aria-hidden="true">◌</text>
    <text v-else-if="iconGlyph" class="lowcode-button__icon" aria-hidden="true">{{ iconGlyph }}</text>
    <text>{{ label }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 按钮：按压后向上抛 press(actionId)；actionId 由分发器按 node.events 供给。
 * disabled 时不抛事件，也不产生按下态（触摸开始直接忽略）。
 * 注意 @tap.stop：防止冒泡到 LowcodeNode root 造成重复 action。
 *
 * 节点级文字样式透传：编辑器在 node.style 里改的字号/字重/颜色/对齐，
 * 以行内样式覆盖本组件的 class 默认值（行内 > class），否则 primary 按钮的
 * color:#fff 与 .lowcode-button 的固定字号会吃掉编辑器的设置——改了看不见。
 */
import { computed, ref, type CSSProperties } from 'vue'
import { glyphOf } from '../icon-glyphs'

const props = defineProps<{
  label: string
  size: string
  tone: string
  iconKey?: string
  block?: boolean
  disabled?: boolean
  /** 真实异步动作进行中：显示 spinner、aria-busy，并阻止重复触发。 */
  loading?: boolean
  actionId?: string
  fontSize?: number
  fontWeight?: string
  textColor?: string
  textAlign?: string
  /** 节点 style.borderRadius 透传（rpx）：此前 pill 圆角写死 full，节点改圆角只作用于包裹层——按钮圆角假能力。 */
  radius?: number
}>()

const iconGlyph = computed(() => glyphOf(props.iconKey))
const pressed = ref(false)

const emit = defineEmits<{
  (e: 'press', actionId: string): void
}>()

const overrideStyle = computed<CSSProperties>(() => {
  const style: CSSProperties = {}
  if (props.fontSize !== undefined) style.fontSize = rpxLength(props.fontSize, true)
  if (props.fontWeight) style.fontWeight = props.fontWeight
  if (props.textColor) style.color = props.textColor
  if (props.textAlign) style.textAlign = props.textAlign as CSSProperties['textAlign']
  if (props.radius !== undefined && Number.isFinite(props.radius)) style.borderRadius = `${rpxLength(props.radius)}`
  return style
})

function onTouchStart(): void {
  if (props.disabled || props.loading) return
  pressed.value = true
}

function onTouchEnd(): void {
  pressed.value = false
}

function onPress(): void {
  if (props.disabled || props.loading) return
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
  transition: opacity 120ms, transform 120ms;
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
  background: var(--feige-danger-solid);
  color: var(--feige-on-danger);
}
.lowcode-button--success {
  background: var(--feige-success-bg);
  color: var(--feige-success-text);
}
.lowcode-button--block {
  display: flex;
  width: 100%;
}
.lowcode-button__icon {
  margin-right: 8rpx;
  line-height: 1;
}
.lowcode-button--hover {
  opacity: 0.82;
}
.lowcode-button--pressed {
  opacity: 0.72;
  transform: scale(0.985);
}
.lowcode-button--disabled {
  opacity: 0.45;
}
.lowcode-button--loading {
  opacity: 0.72;
}
.lowcode-button__spinner {
  margin-right: 8rpx;
  line-height: 1;
  animation: lowcode-button-spin 900ms linear infinite;
}
@keyframes lowcode-button-spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
</style>
