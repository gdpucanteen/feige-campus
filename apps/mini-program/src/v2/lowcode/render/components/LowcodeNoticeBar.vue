<template>
  <view class="lowcode-notice-bar" :style="rootStyle" hover-class="lowcode-notice-bar--hover" @tap.stop="onTap">
    <text v-if="icon" class="lowcode-notice-bar__icon">{{ icon }}</text>
    <view v-else class="feige-i feige-i-notice-gray lowcode-notice-bar__icon" />
    <view class="lowcode-notice-bar__scroller">
      <text
        v-if="scrollable"
        class="lowcode-notice-bar__text lowcode-notice-bar__text--scroll"
        :style="textStyle"
      >{{ text }}</text>
      <text v-else class="lowcode-notice-bar__text" :style="textStyle">{{ text }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 公告条：左侧喇叭图标 + 文案，可选横向滚动播放。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId；
 * 缺省背景 warning-bg、文字 warning 色，均随 --feige-* 暗色适配。
 */
import { computed } from 'vue'

const props = defineProps<{
  text: string
  icon?: string
  scrollable?: boolean
  bgColor?: string
  textColor?: string
  /** 节点 style 的边框/圆角落到公告条本体。 */
  borderColor?: string
  borderWidth?: number
  radius?: number
  surfaceStyle?: Record<string, string>
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-warning-bg)',
  ...(props.radius !== undefined ? { borderRadius: `${rpxLength(props.radius)}` } : {}),
  ...(props.borderWidth !== undefined && props.borderWidth > 0 && props.borderColor !== undefined
    ? { border: `${rpxLength(props.borderWidth)} solid ${props.borderColor}` }
    : {}),
  ...(props.surfaceStyle ?? {}),
}))
const textStyle = computed(() => ({
  color: props.textColor || 'var(--feige-warning)',
}))

function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-notice-bar {
  display: flex;
  box-sizing: border-box;
  width: 100%;
  flex-direction: row;
  align-items: center;
  gap: 16rpx;
  padding: 16rpx 24rpx;
  border-radius: var(--feige-radius-sm);
}
.lowcode-notice-bar--hover { opacity: 0.85; }
.lowcode-notice-bar__icon {
  flex-shrink: 0;
  width: calc(28rpx * var(--feige-font-scale, 1));
  height: calc(28rpx * var(--feige-font-scale, 1));
  font-size: calc(28rpx * var(--feige-font-scale, 1));
}
.lowcode-notice-bar__scroller {
  flex: 1;
  min-width: 0;
  overflow: hidden;
}
.lowcode-notice-bar__text {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  line-height: 1.4;
}
.lowcode-notice-bar__text--scroll {
  display: inline-block;
  white-space: nowrap;
  animation: lowcode-notice-scroll 12s linear infinite;
}
@keyframes lowcode-notice-scroll {
  0% { transform: translateX(100%); }
  100% { transform: translateX(-100%); }
}
</style>
