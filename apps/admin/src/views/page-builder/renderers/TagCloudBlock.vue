<template>
  <div>
    <div v-if="data.layout === 'scroll'" style="display:flex;gap:8px;overflow-x:auto;padding:4px 0">
      <span
        v-for="(tag, i) in parsedTags"
        :key="i"
        :style="tagStyle(tag)"
      >{{ tag.text }}</span>
    </div>
    <div
      v-else
      :style="wrapStyle"
    >
      <span
        v-for="(tag, i) in parsedTags"
        :key="i"
        :style="tagStyle(tag)"
      >{{ tag.text }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, type CSSProperties } from 'vue'
import type { TableRecord } from '@/api'
import { computeTagStyle } from '@feige/page-renderer-schema'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedTags = computed(() => parseJson(props.data.tags))

const wrapStyle = computed<CSSProperties>(() => ({
  display: 'flex',
  flexWrap: 'wrap',
  gap: toNumber(props.data.gap, 8) + 'px',
  padding: '4px 0',
}))

const tagStyle = (tag: { color?: string; text?: string }) => ({
  ...computeTagStyle(tag, props.data, 'admin'),
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})
</script>
