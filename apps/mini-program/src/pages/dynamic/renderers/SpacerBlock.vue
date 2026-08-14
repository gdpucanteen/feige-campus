<template>
  <view :style="{ height: (props.height || 16) * 2 + 'rpx', background: props.bgColor || '#f5f5f5' }" />
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
