<template>
  <view
    :style="{ height: (props.height || 1) * 2 + 'rpx', background: props.dashed ? 'transparent' : (props.color || '#e8e8e8'), margin: (props.margin || 8) * 2 + 'rpx 0', borderTop: props.dashed ? `2rpx dashed ${props.color || '#e8e8e8'}` : 'none' }" />
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
