<template>
  <!-- 自定义HTML (XSS修复: 通过 DOMPurify 净化) -->
  <div v-html="sanitizedHtml" />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { sanitizeHtml } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const sanitizedHtml = computed(() => sanitizeHtml(props.data.html))
</script>
