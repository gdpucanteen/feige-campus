<template>
  <view :style="getTextStyle(props)">{{ props.content }}</view>
</template>

<script setup lang="ts">
import { getTextStyle } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
