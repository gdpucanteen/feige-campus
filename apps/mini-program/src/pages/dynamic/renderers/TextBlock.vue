<template>
  <view :style="getTextStyle(p)">{{ p.content }}</view>
</template>

<script setup lang="ts">
import { getTextStyle } from './composables'
import { computed } from 'vue'

interface TextBlockData {
  content?: string
  fontSize?: number
  color?: string
  fontWeight?: string
  textAlign?: string
  lineHeight?: number
}

interface BlockData {
  type?: string
  props?: TextBlockData
}

const props = defineProps<{ block: BlockData; props: TextBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
