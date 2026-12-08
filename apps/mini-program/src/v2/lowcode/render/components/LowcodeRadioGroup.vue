<template>
  <view class="lowcode-radio-group" :style="groupStyle">
    <text v-if="label" class="lowcode-radio-group__label">{{ label }}</text>
    <text v-if="description" class="lowcode-radio-group__desc">{{ description }}</text>
    <view class="lowcode-radio-group__list" :class="`is-${direction}`">
      <view
        v-for="option in normalizedOptions"
        :key="option.value"
        class="lowcode-radio-group__item"
        :class="{ 'is-active': option.value === inner }"
        :style="itemStyle(option.value)"
        :aria-checked="option.value === inner"
        role="radio"
        @tap.stop="choose(option.value)"
      >
        <view class="lowcode-radio-group__dot" :style="dotStyle(option.value)" />
        <view class="lowcode-radio-group__copy">
          <text class="lowcode-radio-group__option-label">{{ option.label }}</text>
          <text v-if="option.hint" class="lowcode-radio-group__option-hint">{{ option.hint }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, ref, watch } from 'vue'

export interface RadioOption { value: string; label?: string; hint?: string }

const props = withDefaults(defineProps<{
  label: string
  description?: string
  value?: string
  direction?: 'vertical' | 'horizontal'
  options?: RadioOption[]
  accentColor?: string
  textColor?: string
  bgColor?: string
  borderColor?: string
  borderWidth?: number
  radius?: number
}>(), {
  description: '',
  value: '',
  direction: 'vertical',
  options: () => [],
  accentColor: '',
  textColor: '',
  bgColor: '',
  borderColor: '',
  borderWidth: 0,
  radius: 0,
})

const emit = defineEmits<{ (e: 'change', value: string): void }>()

const inner = ref(props.value)
watch(() => props.value, (next) => { inner.value = next })

function choose(value: string): void {
  if (value === inner.value) return
  inner.value = value
  emit('change', value)
}

const normalizedOptions = computed<RadioOption[]>(() => props.options
  .filter((option) => option && typeof option.value === 'string' && option.value !== '')
  .map((option) => ({
    value: option.value,
    label: typeof option.label === 'string' && option.label !== '' ? option.label : option.value,
    hint: typeof option.hint === 'string' ? option.hint : '',
  })))

const groupStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.bgColor) style.backgroundColor = props.bgColor
  if (props.borderColor && props.borderWidth > 0) {
    style.border = `${rpxLength(props.borderWidth)} solid ${props.borderColor}`
  }
  if (props.radius > 0) style.borderRadius = `${rpxLength(props.radius)}`
  if (props.textColor) style.color = props.textColor
  return style
})

function itemStyle(value: string): Record<string, string> {
  const style: Record<string, string> = {}
  if (value === inner.value && props.accentColor) style.borderColor = props.accentColor
  return style
}

function dotStyle(value: string): Record<string, string> {
  const style: Record<string, string> = {}
  if (value === inner.value && props.accentColor) {
    style.borderColor = props.accentColor
    style.backgroundColor = props.accentColor
  }
  return style
}
</script>

<style scoped>
.lowcode-radio-group {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  padding: 16rpx 24rpx;
  box-sizing: border-box;
  background: var(--feige-surface);
  color: var(--feige-text);
}
.lowcode-radio-group__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.lowcode-radio-group__desc { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.45; color: var(--feige-text-tertiary); }
.lowcode-radio-group__list { display: flex; flex-direction: column; gap: 10rpx; margin-top: 4rpx; }
.lowcode-radio-group__list.is-horizontal { flex-direction: row; flex-wrap: wrap; }
.lowcode-radio-group__item {
  display: flex;
  align-items: flex-start;
  gap: 14rpx;
  padding: 18rpx 20rpx;
  border: 2rpx solid var(--feige-hairline);
  border-radius: 16rpx;
  background: var(--feige-surface);
}
.lowcode-radio-group__list.is-horizontal .lowcode-radio-group__item { flex: 1 1 40%; }
.lowcode-radio-group__dot {
  flex: none;
  width: 24rpx;
  height: 24rpx;
  margin-top: 4rpx;
  border: 2rpx solid var(--feige-hairline-strong);
  border-radius: 12rpx;
  background: transparent;
  box-sizing: border-box;
}
.lowcode-radio-group__copy { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
.lowcode-radio-group__option-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.lowcode-radio-group__option-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.45; color: var(--feige-text-tertiary); }
</style>
