<template>
  <view class="lowcode-form-input" :style="wrapperStyle">
    <textarea v-if="type === 'textarea'"
      cursor-spacing="20"
      class="lowcode-form-input__control lowcode-form-input__control--textarea"
      :style="controlStyle"
      :value="innerValue"
      :placeholder="placeholder"
      placeholder-class="lowcode-form-input__placeholder"
      @input="onInput"
    />
    <input v-else
      cursor-spacing="20"
      class="lowcode-form-input__control"
      :style="controlStyle"
      :type="inputType"
      :value="innerValue"
      :placeholder="placeholder"
      placeholder-class="lowcode-form-input__placeholder"
      @input="onInput"
    />
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, ref, watch } from 'vue'

/**
 * 表单输入框：text/number 走单行 input，textarea 走多行 textarea。
 * 配色未显式指定时回退 --feige-* 设计令牌（暗色模式自动适配）。
 * 值变化向上抛 input(value)，供后续表单数据绑定接入。
 */
const props = defineProps<{
  placeholder?: string
  value?: string
  type?: string
  /** 表单字段 key：节点 props 透传，供页面级 formState 收集（form-submit 动作读取）。 */
  fieldKey?: string
  bgColor?: string
  radius?: number
  textColor?: string
  height?: number
  fontSize?: number
  borderColor?: string
  borderWidth?: number
  /** 边框线型（solid/dashed/dotted）：编辑器逐节点可配。 */
  borderStyle?: string
  textAlign?: string
}>()

const emit = defineEmits<{
  (e: 'input', value: string): void
}>()

/**
 * 本地输入态：组件只上抛 input(value)，父层（LowcodeNode/页面 formValues）不一定回写 value。
 * 若模板直接绑 props.value，每次父层重渲染都会把用户刚输入的字冲回旧值。
 * 本地态保证"输入即所见"，仅在外部 value 真正变化（数据绑定/程序赋值）时同步。
 */
const innerValue = ref(props.value ?? '')
watch(
  () => props.value,
  (next) => {
    if (next !== innerValue.value) innerValue.value = next ?? ''
  },
)

const inputType = computed(() => (props.type === 'number' ? 'number' : 'text'))

const wrapperStyle = computed(() => {
  const style: Record<string, string> = {}
  if (props.height !== undefined) style.height = `${rpxLength(props.height)}`
  return style
})

const controlStyle = computed(() => {
  const style: Record<string, string> = {}
  // 默认面走 --feige-field-bg（深色近页面底色），不再回退 surface（深色 #1c1c1c 灰块）。
  style.background = props.bgColor || 'var(--feige-field-bg)'
  if (props.radius !== undefined) style['border-radius'] = `${rpxLength(props.radius)}`
  style.color = props.textColor || 'var(--feige-text)'
  style['font-size'] = `calc(${rpxLength(props.fontSize ?? 28)} * var(--feige-font-scale, 1))`
  // 边框：未配置时回退 CSS 类里的 1rpx 设计令牌边框；borderWidth=0 显式去边。
  // 用长写三件套而非 border 简写：小程序与 jsdom 序列化路径都更稳。
  if (props.borderWidth === 0) {
    style['border-width'] = '0'
    style['border-style'] = 'none'
  } else if (props.borderWidth !== undefined || props.borderColor) {
    style['border-width'] = `${rpxLength(props.borderWidth ?? 1)}`
    style['border-style'] = props.borderStyle || 'solid'
    style['border-color'] = props.borderColor || 'var(--feige-field-border)'
  }
  if (props.textAlign) style['text-align'] = props.textAlign
  return style
})

function onInput(event: Event): void {
  const target = event.target as HTMLInputElement | HTMLTextAreaElement | null
  const next = target?.value ?? ''
  innerValue.value = next
  emit('input', next)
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
  border: 1rpx solid var(--feige-field-border);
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
