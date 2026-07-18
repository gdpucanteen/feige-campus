<template>
  <slot />
</template>

<script setup lang="ts">
import { useLaunch } from '@tarojs/taro'

useLaunch(() => {
  console.log('肥哥校园小程序启动 (Vue3)')
})
</script>

<style>
@import './app.scss';
</style>
