<template>
  <div :style="{ background: data.bgColor || '#fff' }">
    <div :style="gridStyle">
      <div
        v-for="(item, i) in parsedItems"
        :key="i"
        style="display:flex;flex-direction:column;align-items:center;gap:4px;cursor:pointer;padding:8px 0"
      >
        <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ item.icon }}</span>
        <span :style="{ fontSize: toNumber(data.textSize, 12)+'px', color: data.textColor || '#333' }">{{ item.text }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeGridStyle } from '@feige/page-renderer-schema'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedItems = computed(() => parseJson(props.data.items))
const gridStyle = computed(() => computeGridStyle(props.data, 'admin'))
</script>
