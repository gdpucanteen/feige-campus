<template>
  <view class="custom-navbar" :class="{ 'custom-navbar--transparent': transparent }">
    <view class="custom-navbar__status" :style="{ height: statusBarHeight + 'px' }"></view>
    <view class="custom-navbar__bar">
      <view
        v-if="showBack"
        class="custom-navbar__back t-press"
        hover-class="h-icon"
        :hover-start-time="0"
        :hover-stay-time="80"
        @tap="handleBack"
      >
        <view class="fi fi--md fi-chevron-left" />
      </view>
      <text class="custom-navbar__title">{{ title }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'

defineProps<{
  title?: string
  showBack?: boolean
  transparent?: boolean
}>()

const statusBarHeight = Taro.getSystemInfoSync().statusBarHeight || 44

const handleBack = () => Taro.navigateBack({ delta: 1 })
</script>

<style lang="scss">
/* 玻璃层单独抽成 ::before，用 opacity 淡入而不是直接开/关 backdrop-filter ——
   模糊无法平滑过渡，开关会造成"啪"地一跳。
   暗色不再走组件内 isDark 分支：--bg-glass/--text-* 在 :root、系统暗色、
   .theme-dark 三通道下由 app.scss 统一切换。 */
.custom-navbar {
  position: sticky; top: 0; z-index: 1000;

  &::before {
    content: '';
    position: absolute; top: 0; right: 0; bottom: 0; left: 0;
    background: var(--bg-glass);
    box-shadow: inset 0 1rpx 0 var(--glass-highlight), 0 1rpx 0 var(--separator);
    opacity: 1;
    transition: opacity var(--dur-normal) var(--ease-default);

    @supports (backdrop-filter: blur(1px)) {
      backdrop-filter: var(--blur-heavy);
      -webkit-backdrop-filter: var(--blur-heavy);
    }
  }

  /* transparent 不等于"什么都不画"：全站 91 处引用里绝大多数是静态
     :transparent="true" 且没接滚动状态，若底色完全为空，列表文字滚到标题下
     会直接糊在一起。这里退化为自上而下的页面色渐隐，保住吸顶可读性，
     同时不像玻璃那样压住顶部内容。 */
  &--transparent::before {
    background: linear-gradient(180deg,
      rgba(var(--bg-primary-rgb), 0.94) 0%,
      rgba(var(--bg-primary-rgb), 0.55) 55%,
      rgba(var(--bg-primary-rgb), 0) 100%);
    box-shadow: none;

    @supports (backdrop-filter: blur(1px)) {
      backdrop-filter: none;
      -webkit-backdrop-filter: none;
    }
  }

  &__bar {
    height: 88rpx; display: flex; align-items: center; justify-content: center; position: relative;
  }
  /* 用 top/bottom + margin:auto 居中，不用 translateY(-50%) ——
     后者会被按压态的 transform: scale() 覆盖，一按就跳到顶边 */
  &__back {
    position: absolute; left: 16rpx; top: 0; bottom: 0; margin: auto 0;
    width: 68rpx; height: 68rpx;
    display: flex; align-items: center; justify-content: center;
    border-radius: var(--radius-full);
    color: var(--text-primary);
  }
  &__title {
    position: relative;
    font-size: var(--font-lg); font-weight: 600; color: var(--text-primary);
    letter-spacing: -0.6rpx;
  }
}
</style>
