<template>
  <div>
    <div v-if="data.labelPosition === 'top'" style="display:flex;justify-content:space-between;margin-bottom:6px">
      <span style="font-size:13px;color:#666">{{ data.labelText || (data.value + '%') }}</span>
    </div>
    <div style="display:flex;align-items:center;gap:8px">
      <div :style="trackStyle">
        <div :style="barStyle" />
      </div>
      <span v-if="data.showLabel && data.labelPosition === 'right'" style="font-size:13px;color:#666;min-width:40px;text-align:right">{{ data.labelText || (data.value + '%') }}</span>
    </div>
    <div v-if="data.showLabel && data.labelPosition === 'inside'" style="position:relative">
      <span style="position:absolute;right:8px;top:50%;transform:translateY(-50%);font-size:11px;color:#fff;font-weight:600">{{ data.labelText || (data.value + '%') }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeProgressBarStyle } from '@feige/page-renderer-schema'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const trackStyle = computed(() => ({
  flex: 1,
  height: toNumber(props.data.height, 12) + 'px',
  background: props.data.trackColor || '#e8e8e8',
  borderRadius: toNumber(props.data.borderRadius, 6) + 'px',
  overflow: 'hidden',
  position: 'relative' as const,
}))
const barStyle = computed(() => computeProgressBarStyle(props.data, 'admin'))
</script>
