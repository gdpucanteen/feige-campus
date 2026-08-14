<template>
  <view style="padding: 24rpx; color: #ccc; text-align: center">
    <text style="font-size: 28rpx">未知组件: {{ block.type }}</text>
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
defineProps<{ block: any; props: Record<string, any> }>()
</script>
