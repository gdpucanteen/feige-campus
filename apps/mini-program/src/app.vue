<template>
  <slot />
</template>

<script setup lang="ts">
import { useLaunch } from '@tarojs/taro'

useLaunch(() => {
  // 小程序启动钩子
})
</script>

<style>
@import './app.scss';
</style>
