<template>
  <view class="transition-fade" :class="`transition-fade--${state}`">
    <slot />
  </view>
</template>

<script setup lang="ts">
/**
 * N1: Transition 组件 — CSS 过渡动画封装
 * 支持 fade、slide、scale 等动画类型
 */
import { useAnimation, type AnimationType } from '@/composables/useAnimation'

interface Props {
  type?: AnimationType
  show?: boolean
  duration?: number
}

const props = withDefaults(defineProps<Props>(), {
  type: 'fade',
  show: true,
  duration: 300,
})

const { state, isVisible: _isVisible, enter, leave } = useAnimation()

// 监听 show 变化
import { watch } from 'vue'
watch(
  () => props.show,
  (show) => {
    if (show) {
      enter({ type: props.type, duration: props.duration })
    } else {
      leave({ type: props.type, duration: props.duration })
    }
  },
  { immediate: true },
)
</script>

<style lang="scss">
.transition-fade {
  transition: all 0.3s ease;

  &--enter { opacity: 1; transform: translateY(0) scale(1); }
  &--leave { opacity: 0; transform: translateY(-20rpx) scale(0.95); }
  &--idle { opacity: 0; }
}

// slide-up
.transition-fade--slide-up.transition-fade--enter { transform: translateY(0); opacity: 1; }
.transition-fade--slide-up.transition-fade--leave { transform: translateY(40rpx); opacity: 0; }

// slide-down
.transition-fade--slide-down.transition-fade--enter { transform: translateY(0); opacity: 1; }
.transition-fade--slide-down.transition-fade--leave { transform: translateY(-40rpx); opacity: 0; }

// scale
.transition-fade--scale.transition-fade--enter { transform: scale(1); opacity: 1; }
.transition-fade--scale.transition-fade--leave { transform: scale(0.8); opacity: 0; }

// bounce
.transition-fade--bounce.transition-fade--enter { animation: bounce-in 0.4s ease; }
@keyframes bounce-in {
  0% { transform: scale(0.3); opacity: 0; }
  50% { transform: scale(1.05); opacity: 1; }
  70% { transform: scale(0.95); }
  100% { transform: scale(1); }
}
</style>
