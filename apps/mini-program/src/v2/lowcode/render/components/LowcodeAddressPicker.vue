<template>
  <view class="lowcode-address-picker" :style="wrapperStyle">
    <text v-if="label" class="lowcode-address-picker__label" :style="labelStyle">{{ label }}</text>
    <picker
      class="lowcode-address-picker__control"
      mode="selector"
      :range="labelList"
      :value="selectedIndex"
      :disabled="disabled"
      @change="onPick"
    >
      <view class="lowcode-address-picker__inner" :style="innerStyle">
        <text :class="{ 'lowcode-address-picker__value--placeholder': !selectedLabel }" :style="valueStyle">
          {{ selectedLabel || placeholder }}
        </text>
        <text class="lowcode-address-picker__arrow" :style="arrowStyle">▾</text>
      </view>
    </picker>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 地址选择器：取件/送货地址等场景的可配置下拉选择器。
 * 标签、占位、选项、边框、圆角、高度、文字颜色全部来自 props（编辑器可编辑）。
 * 端侧用 Taro <picker mode="selector">，weapp 原生选择器 / H5 下拉，零后端依赖。
 * 选中值保存在本地；业务提交由所在页面的表单/动作链路负责（本组件只负责外观与选择态）。
 */
import { computed, ref, watch, type CSSProperties } from 'vue'

export type AddressOption = { value: string; label: string }

const props = withDefaults(
  defineProps<{
    label?: string
    placeholder?: string
    value?: string
    /** 表单字段 key：节点 props 透传，供页面级 formState 收集（form-submit 动作读取）。 */
    fieldKey?: string
    options?: AddressOption[]
    disabled?: boolean
    bgColor?: string
    textColor?: string
    placeholderColor?: string
    borderColor?: string
    borderWidth?: number
    radius?: number
    height?: number
    fontSize?: number
    textAlign?: string
  }>(),
  {
    placeholder: '',
    options: () => [],
    // 输入面默认必须跟随页面皮肤/暗色令牌：白底会在深色页上变成一块刺眼灰块。
    bgColor: 'var(--feige-field-bg)',
    borderColor: 'var(--feige-field-border)',
    borderWidth: 1,
    radius: 12,
    height: 88,
    fontSize: 28,
  },
)

/**
 * 本地选中态：组件只上抛 change(value,label)，父层不一定回写 value。
 * 若直接读 props.value，用户选完父层一重渲染就会退回占位态。
 */
const innerValue = ref(props.value ?? '')
watch(
  () => props.value,
  (next) => {
    if (next !== innerValue.value) innerValue.value = next ?? ''
  },
)

const selectedIndex = computed(() => {
  const index = props.options.findIndex((o) => o.value === innerValue.value)
  return index >= 0 ? index : 0
})
const labelList = computed(() => props.options.map((o) => o.label))
const selectedLabel = computed(() => props.options[selectedIndex.value]?.label ?? '')

/** token 引用（token:xxx）在运行时由主题层解析，这里原样透出。 */
function resolveColor(value: string | undefined): string | undefined {
  return value && !value.startsWith('token:') ? value : undefined
}

const wrapperStyle = computed<CSSProperties>(() => ({
  display: 'flex',
  alignItems: 'center',
  height: `${rpxLength(props.height)}`,
  padding: `0 ${rpxLength(24)}`,
  backgroundColor: resolveColor(props.bgColor),
  borderColor: resolveColor(props.borderColor),
  borderStyle: (props.borderWidth ?? 0) > 0 ? 'solid' : 'none',
  borderWidth: `${rpxLength(props.borderWidth ?? 0)}`,
  borderRadius: `${rpxLength(props.radius)}`,
  overflow: 'hidden',
}))

const labelStyle = computed<CSSProperties>(() => ({
  flexShrink: 0,
  marginRight: rpxLength(16),
  color: resolveColor(props.textColor) ?? 'var(--feige-text)',
  fontSize: `calc(${rpxLength(props.fontSize)} * var(--feige-font-scale, 1))`,
  fontWeight: 500,
}))

const innerStyle = computed<CSSProperties>(() => ({
  flex: 1,
  display: 'flex',
  alignItems: 'center',
  justifyContent: props.textAlign === 'center' ? 'center' : 'space-between',
  minWidth: 0,
}))

const valueStyle = computed<CSSProperties>(() => ({
  flex: 1,
  minWidth: 0,
  overflow: 'hidden',
  textOverflow: 'ellipsis',
  whiteSpace: 'nowrap',
  // 选中态用 textColor、占位态用 placeholderColor，两态分明
  color: selectedLabel.value
    ? (resolveColor(props.textColor) ?? 'var(--feige-text)')
    : (resolveColor(props.placeholderColor) ?? 'var(--feige-text-secondary)'),
  fontSize: `calc(${rpxLength(props.fontSize)} * var(--feige-font-scale, 1))`,
}))

const arrowStyle = computed<CSSProperties>(() => ({
  flexShrink: 0,
  marginLeft: rpxLength(12),
  color: resolveColor(props.placeholderColor) ?? 'var(--feige-text-tertiary)',
  fontSize: `calc(${rpxLength(props.fontSize)} * var(--feige-font-scale, 1))`,
}))

const emit = defineEmits<{
  (e: 'change', value: string, label: string): void
}>()

function onPick(event: { detail: { value: string | number } }): void {
  const index = Number(event.detail.value)
  const option = props.options[index]
  if (option) {
    innerValue.value = option.value
    emit('change', option.value, option.label)
  }
}
</script>

<style scoped>
.lowcode-address-picker__value--placeholder {
  /* 占位态由 valueStyle 的 placeholderColor 负责，此处仅兜底保证不继承选中色 */
}
</style>
