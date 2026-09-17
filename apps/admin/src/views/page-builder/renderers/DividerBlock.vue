<template>
  <div :style="dividerStyle" />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeDividerStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const dividerStyle = computed(() => computeDividerStyle(props.data, 'admin'))
</script>
