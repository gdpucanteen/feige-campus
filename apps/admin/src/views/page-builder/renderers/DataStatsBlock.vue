<template>
  <div :style="frameStyle">
    <div
      v-for="(stat, i) in parsedStats"
      :key="i"
      style="text-align:center;padding:12px"
    >
      <div style="font-size:24px">
        {{ stat.icon }}
      </div>
      <div style="font-size:20px;font-weight:bold;color:var(--accent, var(--feige-primary));margin-top:4px">
        {{ stat.value }}<span style="font-size:12px;color:#999;font-weight:normal;margin-left:2px">{{ stat.unit }}</span>
      </div>
      <div style="font-size:12px;color:#999;margin-top:2px">
        {{ stat.label }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedStats = computed(() => parseJson(props.data.stats))
const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  display: 'grid',
  gridTemplateColumns: `repeat(${toNumber(props.data.columns, 3)}, 1fr)`,
}))
</script>
