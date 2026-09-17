<template>
  <view :class="themeStore.themeClass">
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
import { useLaunch, useDidShow } from '@tarojs/taro'
import PrivacyPopup from '@/components/PrivacyPopup.vue'
import { usePrivacy } from '@/composables/usePrivacy'
import { useThemeStore } from '@/stores/theme'

const { showPrivacyPopup, initPrivacy, agreePrivacy, refusePrivacy } = usePrivacy()
const themeStore = useThemeStore()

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

<style>
@import './app.scss';
</style>
