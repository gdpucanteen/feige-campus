<template>
  <text class="lowcode-icon" :style="iconStyle">{{ glyph }}</text>
</template>

<script setup lang="ts">
/** 图标：v1 用受限字符字形表（manifest propsSchema enum 同源约束），未知 key 由分发器 fallback。 */
import { computed } from 'vue'

const GLYPHS: Record<string, string> = {
  'arrow-right': '›',
  close: '×',
  location: '◉',
  clock: '◐',
  fire: '▲',
  star: '★',
}

const props = defineProps<{
  iconKey: string
  size: number
}>()

const glyph = computed(() => GLYPHS[props.iconKey] ?? '')
const iconStyle = computed(() => ({ 'font-size': `${props.size}rpx`, 'line-height': '1' }))
</script>
