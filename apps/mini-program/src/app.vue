<template>
  <view>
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
import { useLaunch } from '@tarojs/taro'
import PrivacyPopup from '@/components/PrivacyPopup.vue'
import { usePrivacy } from '@/composables/usePrivacy'

const { showPrivacyPopup, initPrivacy, agreePrivacy, refusePrivacy } = usePrivacy()

useLaunch(() => {
  // T5.7: 小程序启动时初始化隐私模块
  initPrivacy()
})
</script>

<style>
@import './app.scss';
</style>
