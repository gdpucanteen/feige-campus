<template>
  <view style="padding: 24rpx; text-align: center">
    <text style="font-size: 24rpx; color: #ccc">未知组件: {{ block?.type || 'unknown' }}</text>
  </view>
</template>

<script setup lang="ts">
interface BlockData {
  type?: string
  props?: Record<string, unknown>
}

defineProps<{ block: BlockData; props: Record<string, unknown> }>()
</script>
