<template>
  <view
    class="lowcode-switch-row"
    :class="{ 'is-disabled': disabled }"
    :style="rowStyle"
    @tap.stop="toggle"
  >
    <view class="lowcode-switch-row__copy">
      <text class="lowcode-switch-row__label">{{ label }}</text>
      <text v-if="description" class="lowcode-switch-row__desc">{{ description }}</text>
    </view>
    <view
      class="lowcode-switch-row__track"
      :class="{ 'is-on': inner }"
      :style="trackStyle"
      role="switch"
      :aria-checked="inner"
    >
      <view class="lowcode-switch-row__knob" :style="knobStyle" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, ref, watch } from 'vue'

const props = withDefaults(defineProps<{
  label: string
  description?: string
  value?: boolean
  disabled?: boolean
  accentColor?: string
  textColor?: string
  bgColor?: string
  borderColor?: string
  borderWidth?: number
  radius?: number
}>(), {
  description: '',
  value: false,
  disabled: false,
  accentColor: '',
  textColor: '',
  bgColor: '',
  borderColor: '',
  borderWidth: 0,
  radius: 0,
})

const emit = defineEmits<{ (e: 'change', value: boolean): void }>()

/** 本地态：父层不回写 value 时点击也立即生效，避免开关看起来"点了没反应"。 */
const inner = ref(props.value)
watch(() => props.value, (next) => { inner.value = next })

function toggle(): void {
  if (props.disabled) return
  inner.value = !inner.value
  emit('change', inner.value)
}

const rowStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.bgColor) style.backgroundColor = props.bgColor
  if (props.borderColor && props.borderWidth > 0) {
    style.border = `${rpxLength(props.borderWidth)} solid ${props.borderColor}`
  }
  if (props.radius > 0) style.borderRadius = `${rpxLength(props.radius)}`
  if (props.textColor) style.color = props.textColor
  return style
})

const trackStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (inner.value && props.accentColor) style.backgroundColor = props.accentColor
  return style
})

const knobStyle = computed<Record<string, string>>(() => ({
  // 轨道 76rpx、滑块 36rpx、左右各留 4rpx：最大位移只能是 76-36-4-4=32rpx。
  // 这里原写 36rpx，滑块右缘会越出轨道 4rpx（768 宽实测页面横向溢出 2px）。
  transform: inner.value ? `translateX(${rpxLength(32)})` : 'translateX(0)',
}))
</script>

<style scoped>
.lowcode-switch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  min-height: 88rpx;
  padding: 16rpx 24rpx;
  box-sizing: border-box;
  background: var(--feige-surface);
  color: var(--feige-text);
}
.lowcode-switch-row.is-disabled { opacity: 0.55; }
.lowcode-switch-row__copy { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.lowcode-switch-row__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.4; color: var(--feige-text); }
.lowcode-switch-row__desc { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.45; color: var(--feige-text-tertiary); }
.lowcode-switch-row__track {
  position: relative;
  flex: none;
  width: 76rpx;
  height: 44rpx;
  border-radius: 22rpx;
  background: var(--feige-surface-muted);
  transition: background-color 0.18s ease;
}
.lowcode-switch-row__track.is-on { background: var(--feige-primary); }
.lowcode-switch-row__knob {
  position: absolute;
  top: 4rpx;
  left: 4rpx;
  width: 36rpx;
  height: 36rpx;
  border-radius: 18rpx;
  background: var(--feige-switch-knob);
  transition: transform 0.18s ease;
}
.lowcode-switch-row__track.is-on .lowcode-switch-row__knob { background: var(--feige-primary-contrast); }
</style>
