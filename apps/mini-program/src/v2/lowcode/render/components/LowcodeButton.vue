<template>
  <view
    class="lowcode-button"
    :class="[`lowcode-button--${tone}`, `lowcode-button--${size}`, { 'lowcode-button--disabled': disabled }]"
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
 */
const props = defineProps<{
  label: string
  size: string
  tone: string
  disabled?: boolean
  actionId?: string
}>()

const emit = defineEmits<{
  (e: 'press', actionId: string): void
}>()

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
  color: #ffffff;
}
.lowcode-button--secondary {
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
.lowcode-button--ghost {
  background: transparent;
  color: var(--feige-text);
  border: 1rpx solid var(--feige-border);
}
.lowcode-button--danger {
  background: var(--feige-danger);
  color: #ffffff;
}
.lowcode-button--hover {
  opacity: 0.82;
}
.lowcode-button--disabled {
  opacity: 0.45;
}
</style>
