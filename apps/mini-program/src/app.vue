<template>
  <view>
    <slot />
  </view>
</template>

<script setup lang="ts">
/**
 * V2-only 应用外壳。
 *
 * V1 的隐私弹层（PrivacyPopup/usePrivacy）、全局主题 store 与全局设计系统
 * app.scss 均已随 V1 下线删除 —— V2 页面使用系统默认导航栏与页面内样式，
 * 不依赖任何全局 CSS 变量或全局组件。
 */
</script>
