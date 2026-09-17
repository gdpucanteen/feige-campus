<template>
  <view class="custom-navbar" :class="{ 'custom-navbar--transparent': transparent }">
    <view class="custom-navbar__status" :style="{ height: statusBarHeight + 'px' }"></view>
    <view class="custom-navbar__bar">
      <view
        v-if="showBack"
        class="custom-navbar__back press-scale"
        @tap="handleBack"
      >
        <text class="custom-navbar__back-icon">‹</text>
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
/* UI 升级 2026-09: 全面 token 化。
   暗色不再依赖组件内的 isDark 分支 / prefers-color-scheme 块 —
   --bg-glass/--text-* 变量在 :root、系统暗色、.theme-dark 三通道下自动切换，
   与 app.vue 的手动暗色开关保持一致。玻璃底 + 毛玻璃模糊（不支持的渲染器降级为半透明底）。 */
.custom-navbar {
  position: sticky; top: 0; z-index: 1000;
  background: var(--bg-glass);
  border-bottom: 1rpx solid var(--glass-border);

  @supports (backdrop-filter: blur(1px)) {
    backdrop-filter: blur(40rpx) saturate(180%);
    -webkit-backdrop-filter: blur(40rpx) saturate(180%);
  }

  &--transparent {
    background: transparent;
    border-bottom-color: transparent;
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
  }

  &__bar {
    height: 88rpx; display: flex; align-items: center; justify-content: center; position: relative;
  }
  &__back {
    position: absolute; left: 12rpx; top: 50%; transform: translateY(-50%);
    width: 64rpx; height: 64rpx;
    display: flex; align-items: center; justify-content: center;
    border-radius: var(--radius-full);
    transition: background-color var(--dur-fast) var(--ease-default);

    &:active { background: var(--bg-accent-soft); }
  }
  &__back-icon {
    font-size: 48rpx; color: var(--text-primary);
    line-height: 1; margin-top: -6rpx;
  }
  &__title {
    font-size: var(--font-lg); font-weight: 600; color: var(--text-primary);
    letter-spacing: -0.5rpx;
  }
}
</style>
