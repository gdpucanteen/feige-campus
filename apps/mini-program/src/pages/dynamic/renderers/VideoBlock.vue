<template>
  <video :src="props.src" :poster="props.poster"
    :autoplay="props.autoplay" :loop="props.loop" :controls="props.controls"
    :style="{ width: '100%', height: (props.height || 200) * 2 + 'rpx', borderRadius: (props.borderRadius || 8) * 2 + 'rpx' }" />
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
