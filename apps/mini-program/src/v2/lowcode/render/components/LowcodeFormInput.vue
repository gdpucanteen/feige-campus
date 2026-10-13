<template>
  <view class="lowcode-form-input" :style="wrapperStyle">
    <textarea
      v-if="type === 'textarea'"
      class="lowcode-form-input__control lowcode-form-input__control--textarea"
      :style="controlStyle"
      :value="value"
      :placeholder="placeholder"
      placeholder-class="lowcode-form-input__placeholder"
    />
    <input
      v-else
      class="lowcode-form-input__control"
      :style="controlStyle"
      :type="inputType"
      :value="value"
      :placeholder="placeholder"
      placeholder-class="lowcode-form-input__placeholder"
      @input="onInput"
    />
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'

/**
 * 表单输入框：text/number 走单行 input，textarea 走多行 textarea。
 * 配色未显式指定时回退 --feige-* 设计令牌（暗色模式自动适配）。
 * 值变化向上抛 input(value)，供后续表单数据绑定接入。
 */
const props = defineProps<{
  placeholder?: string
  value?: string
  type?: string
  bgColor?: string
  radius?: number
  textColor?: string
  height?: number
  fontSize?: number
}>()

const emit = defineEmits<{
  (e: 'input', value: string): void
}>()

const inputType = computed(() => (props.type === 'number' ? 'number' : 'text'))

const wrapperStyle = computed(() => {
  const style: Record<string, string> = {}
  if (props.height !== undefined) style.height = `${props.height}rpx`
  return style
})

const controlStyle = computed(() => {
  const style: Record<string, string> = {}
  style.background = props.bgColor || 'var(--feige-surface)'
  if (props.radius !== undefined) style['border-radius'] = `${props.radius}rpx`
  style.color = props.textColor || 'var(--feige-text)'
  style['font-size'] = `calc(${props.fontSize ?? 28}rpx * var(--feige-font-scale, 1))`
  return style
})

function onInput(event: Event): void {
  const target = event.target as HTMLInputElement | null
  emit('input', target?.value ?? '')
}
</script>

<style>
.lowcode-form-input {
  width: 100%;
}
.lowcode-form-input__control {
  display: block;
  box-sizing: border-box;
  width: 100%;
  height: 100%;
  padding: 0 24rpx;
  border: 1rpx solid var(--feige-border);
  outline: none;
}
.lowcode-form-input__control--textarea {
  min-height: 120rpx;
  padding: 16rpx 24rpx;
}
.lowcode-form-input__placeholder {
  color: var(--feige-text-tertiary);
}
</style>
