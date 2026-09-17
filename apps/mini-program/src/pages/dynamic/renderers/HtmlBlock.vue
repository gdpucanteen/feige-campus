<template>
  <view :style="getWrapperStyle(p)">
    <rich-text :nodes="sanitizedHtml" />
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { sanitizeHtml } from '@/utils/sanitize'
import { getWrapperStyle } from './composables'

interface HtmlBlockData {
  content?: string
  html?: string
  bgColor?: string
  borderRadius?: number
  [key: string]: unknown
}

interface BlockData {
  type?: string
  props?: HtmlBlockData
}

const props = defineProps<{ block: BlockData; props: HtmlBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
const sanitizedHtml = computed(() =>
  sanitizeHtml(String(p.value.content || p.value.html || '')),
)
</script>
