<template>
  <text class="lowcode-icon" :style="iconStyle">{{ glyph }}</text>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/** 图标：v1 用受限字符字形表（manifest propsSchema enum 同源约束），未知 key 由分发器 fallback。 */
import { computed } from 'vue'
import { glyphOf } from '../icon-glyphs'

const props = defineProps<{
  iconKey: string
  size: number
}>()

const glyph = computed(() => glyphOf(props.iconKey))
const iconStyle = computed(() => ({ 'font-size': `${rpxLength(props.size)}`, 'line-height': '1' }))
</script>
