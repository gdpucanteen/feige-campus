<template>
  <view class="custom-navbar" :class="{ 'custom-navbar--transparent': transparent, 'custom-navbar--dark': isDark }">
    <view class="custom-navbar__status" :style="{ height: statusBarHeight + 'px' }"></view>
    <view class="custom-navbar__bar">
      <view v-if="showBack" class="custom-navbar__back" @tap="handleBack">
        <text class="custom-navbar__back-icon">‹</text>
      </view>
      <text class="custom-navbar__title">{{ title }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { ref, onMounted } from 'vue'

defineProps<{
  title?: string
  showBack?: boolean
  transparent?: boolean
}>()

// M17修复: 支持暗色模式，读取系统主题
const isDark = ref(false)
onMounted(() => {
  try {
    const info = Taro.getSystemInfoSync()
    isDark.value = info.theme === 'dark'
  } catch (e) { console.warn('获取系统信息失败', e) }
})

const statusBarHeight = Taro.getSystemInfoSync().statusBarHeight || 44

const handleBack = () => Taro.navigateBack({ delta: 1 })
</script>

<style lang="scss">
.custom-navbar {
  position: sticky; top: 0; z-index: 1000; background: #fff;
  &--transparent { background: transparent; }
  /* M17修复: 暗色模式支持 */
  &--dark {
    background: #1a1a1a;
    .custom-navbar__title { color: #fff; }
    .custom-navbar__back-icon { color: #fff; }
  }
  &__bar {
    height: 88rpx; display: flex; align-items: center; justify-content: center; position: relative;
  }
  &__back { position: absolute; left: 20rpx; top: 50%; transform: translateY(-50%); }
  &__back-icon { font-size: 48rpx; color: #333; }
  &__title { font-size: 32rpx; font-weight: 600; color: #333; }
}
@media (prefers-color-scheme: dark) {
  .custom-navbar { background: #1a1a1a; }
  .custom-navbar__title { color: #fff; }
  .custom-navbar__back-icon { color: #fff; }
}
</style>
