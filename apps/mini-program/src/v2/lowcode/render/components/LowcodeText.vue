<template>
  <view v-if="clamped" class="lowcode-text__clamp" :style="clampStyle">
    <text>{{ content }}</text>
  </view>
  <text v-else>{{ content }}</text>
</template>

<script setup lang="ts">
/** 文本：多行截断用 -webkit-line-clamp（weapp/H5 双端一致）。 */
import { computed, type CSSProperties } from 'vue'

const props = defineProps<{
  content: string
  lines?: number
  ellipsis?: boolean
}>()

const clamped = computed(() => (props.lines ?? 0) > 0 || props.ellipsis === true)
const clampStyle = computed<CSSProperties>(() => {
  const lines = props.lines ?? 1
  return {
    display: '-webkit-box',
    WebkitLineClamp: String(lines),
    WebkitBoxOrient: 'vertical',
    overflow: 'hidden',
  }
})
</script>
