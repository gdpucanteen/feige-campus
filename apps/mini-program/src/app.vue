<template>
  <view :class="themeStore.themeClass" :style="rootStyle">
    <slot />
    <!-- T5.7: 隐私政策弹层 -->
    <PrivacyPopup
      :visible="showPrivacyPopup"
      @agree="agreePrivacy"
      @refuse="refusePrivacy"
    />
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import Taro, { useLaunch, useDidShow } from '@tarojs/taro'
import PrivacyPopup from '@/components/PrivacyPopup.vue'
import { usePrivacy } from '@/composables/usePrivacy'
import { useThemeStore } from '@/stores/theme'

const { showPrivacyPopup, initPrivacy, agreePrivacy, refusePrivacy } = usePrivacy()
const themeStore = useThemeStore()

/**
 * 状态栏高度注入为 CSS 变量，供吸顶层（首页分段控件等）算 top。
 * --font-scale 也在这里落地：themeStore 此前只把它写进 storage，小程序端没有
 * document 可操作，结果"字体大小"设置实际不生效。
 */
let statusBarHeight = 0
try {
  statusBarHeight = Taro.getSystemInfoSync().statusBarHeight || 0
} catch { /* 非小程序环境兜底为 0 */ }
const rootStyle = computed(
  () => `--status-bar: ${statusBarHeight}px; --font-scale: ${themeStore.fontScale}`,
)

useLaunch(() => {
  // T5.7: 小程序启动时初始化隐私模块
  initPrivacy()
  // P1-4: 启动时初始化全局主题（暗色模式 + 字号）
  themeStore.init()
})

useDidShow(() => {
  // P1-4: 每次 App 显示时重新检测系统主题（auto 模式下跟随系统）
  themeStore.onSystemThemeChange()
})
</script>

<style lang="scss">
@use './app.scss';
</style>
