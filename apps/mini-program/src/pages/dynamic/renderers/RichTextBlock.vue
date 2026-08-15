<template>
  <view :style="getWrapperStyle(p)">
    <rich-text :nodes="p.content || ''" />
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface RichTextBlockData {
  content?: string
  bgColor?: string
  borderRadius?: number
  padding?: number
}

interface BlockData {
  type?: string
  props?: RichTextBlockData
}

const props = defineProps<{ block: BlockData; props: RichTextBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
