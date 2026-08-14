<template>
  <rich-text :nodes="sanitizeHtml(props.html)" :style="{ fontSize: (props.fontSize||14)*2+'rpx', color: props.color }" />
</template>

<script setup lang="ts">
import { sanitizeHtml } from '@/utils/sanitize'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
