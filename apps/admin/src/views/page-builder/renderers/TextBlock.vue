<template>
  <div :style="textStyle">{{ data.content }}</div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeTextStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const textStyle = computed(() => computeTextStyle(props.data, 'admin'))
</script>
