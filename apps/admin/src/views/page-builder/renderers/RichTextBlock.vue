<template>
  <!-- 富文本 (XSS修复: 通过 DOMPurify 净化后渲染) -->
  <div
    :style="{ fontSize: toNumber(data.fontSize, 14)+'px', color: data.color, lineHeight: 1.8 }"
    v-html="sanitizedHtml"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, sanitizeHtml } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const sanitizedHtml = computed(() => sanitizeHtml(props.data.html))
</script>
