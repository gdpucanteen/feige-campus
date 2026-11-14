<template>
  <view
    class="lowcode-form-button"
    :style="buttonStyle"
    hover-class="lowcode-form-button--hover"
    :hover-stay-time="60"
    aria-role="button"
  >
    <text>{{ label }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'

/**
 * 表单按钮：纯样式配置的提交/操作按钮。
 * 不在内部 stop 冒泡，点击沿 LowcodeNode root 的 tap 动作链路触发 action（与 image/公告条一致），
 * 避免与 rootTapActionId 重复触发。配色未指定时回退 --feige-cta。
 */
const props = defineProps<{
  label?: string
  bgColor?: string
  textColor?: string
  radius?: number
  height?: number
  fontSize?: number
  fontWeight?: string
  borderColor?: string
  borderWidth?: number
}>()

const buttonStyle = computed(() => {
  const style: Record<string, string> = {}
  style.background = props.bgColor || 'var(--feige-cta)'
  style.color = props.textColor || 'var(--feige-on-cta)'
  style['border-radius'] = props.radius !== undefined ? `${props.radius}rpx` : 'var(--feige-radius-full)'
  if (props.height !== undefined) style.height = `${props.height}rpx`
  style['font-size'] = `calc(${props.fontSize ?? 30}rpx * var(--feige-font-scale, 1))`
  if (props.fontWeight) style['font-weight'] = props.fontWeight
  // 描边按钮：显式给了边框粗细才写内联边框（配合透明背景做 outline 变体）。
  // 长写三件套而非 border 简写：小程序与 jsdom 序列化路径都更稳。
  if (props.borderWidth !== undefined && props.borderWidth > 0) {
    style['border-width'] = `${props.borderWidth}rpx`
    style['border-style'] = 'solid'
    style['border-color'] = props.borderColor || 'currentColor'
  }
  return style
})
</script>

<style>
.lowcode-form-button {
  display: flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  width: 100%;
  height: 88rpx;
  line-height: 1;
}
.lowcode-form-button--hover {
  opacity: 0.85;
}
</style>
