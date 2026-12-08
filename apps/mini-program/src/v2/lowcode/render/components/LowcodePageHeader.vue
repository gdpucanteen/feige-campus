<template>
  <view class="lowcode-page-header" :style="rootStyle">
    <view class="lowcode-page-header__side lowcode-page-header__side--left">
      <text
        v-if="showBack"
        class="lowcode-page-header__back"
        hover-class="lowcode-page-header__back--hover"
        @tap.stop="onBack"
      >{{ backGlyph }}</text>
    </view>
    <text class="lowcode-page-header__title" :style="titleStyle">{{ title }}</text>
    <view class="lowcode-page-header__side lowcode-page-header__side--right" @tap.stop="onRight">
      <text v-if="rightText" class="lowcode-page-header__right-text">{{ rightText }}</text>
      <text v-else-if="rightIcon" class="lowcode-page-header__right-icon">{{ rightGlyph }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 页面顶栏：左侧返回、居中标题、右侧操作区。
 * 返回/右侧点击均上抛事件，由分发器按 node.events(tap) 供给 actionId；
 * 颜色/尺寸均可由 props 覆盖，缺省走 --feige-* 设计令牌（暗色自动适配）。
 */
import { computed } from 'vue'

const props = defineProps<{
  title: string
  titleColor?: string
  titleSize?: number
  showBack?: boolean
  backIcon?: string
  rightText?: string
  rightIcon?: string
  bgColor?: string
  height?: number
  showBorder?: boolean
}>()

const emit = defineEmits<{
  (e: 'back'): void
  (e: 'right-tap'): void
}>()

const height = props.height ?? 88
const showBack = props.showBack !== false
const showBorder = props.showBorder !== false
const backGlyph = props.backIcon === 'close' ? '×' : '‹'
const rightGlyph = '›'

const rootStyle = computed(() => ({
  height: `${rpxLength(height)}`,
  backgroundColor: props.bgColor || 'var(--feige-bg)',
  borderBottom: showBorder ? `${rpxLength(1)} solid var(--feige-hairline)` : '0',
}))
const titleStyle = computed(() => ({
  color: props.titleColor || 'var(--feige-text)',
  fontSize: `calc(${rpxLength((props.titleSize ?? 32))} * var(--feige-font-scale, 1))`,
}))

function onBack(): void { emit('back') }
function onRight(): void {
  if (props.rightText || props.rightIcon) emit('right-tap')
}
</script>

<style>
.lowcode-page-header {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 24rpx;
  box-sizing: border-box;
}
.lowcode-page-header__side {
  display: flex;
  align-items: center;
  min-width: 96rpx;
}
.lowcode-page-header__side--right {
  justify-content: flex-end;
}
.lowcode-page-header__back {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 56rpx;
  height: 56rpx;
  font-size: calc(44rpx * var(--feige-font-scale, 1));
  line-height: 1;
  color: var(--feige-text);
}
.lowcode-page-header__back--hover { opacity: 0.6; }
.lowcode-page-header__title {
  position: absolute;
  left: 50%;
  transform: translateX(-50%);
  max-width: 60%;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-weight: 600;
  line-height: 1.2;
}
.lowcode-page-header__right-text {
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary);
}
.lowcode-page-header__right-icon {
  font-size: calc(36rpx * var(--feige-font-scale, 1));
  color: var(--feige-text);
}
</style>
