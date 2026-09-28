<template>
  <view class="feige-app-shell">
    <slot />
  </view>
</template>

<script setup lang="ts">
// V2 全局外壳：设计 token 通过 app.scss 注入，主题由 shared/theme 统一持久化。
</script>

<style lang="scss">
.feige-app-shell { min-height: 100vh; background: var(--feige-bg); }
</style>
