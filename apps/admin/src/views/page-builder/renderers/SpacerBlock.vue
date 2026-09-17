<template>
  <div :style="spacerStyle" />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeSpacerStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const spacerStyle = computed(() => computeSpacerStyle(props.data, 'admin'))
</script>
