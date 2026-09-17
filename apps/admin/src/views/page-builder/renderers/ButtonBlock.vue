<template>
  <div style="padding: 0">
    <button
      :style="btnStyle"
      @click="noop"
    >
      {{ data.text }}
    </button>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeButtonStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const noop = () => { /* noop */ }
const btnStyle = computed(() => ({
  ...computeButtonStyle(props.data, 'admin'),
  cursor: 'pointer',
}))
</script>
