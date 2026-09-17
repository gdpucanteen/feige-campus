<template>
  <div style="display:flex;flex-direction:column;align-items:center;justify-content:center">
    <div :style="{ position:'relative', width:toNumber(data.size, 120)+'px', height:toNumber(data.size, 120)+'px' }">
      <svg :width="toNumber(data.size, 120)" :height="toNumber(data.size, 120)" style="transform:rotate(-90deg)">
        <defs>
          <linearGradient :id="'ring-grad-' + toNumber(data.size, 120)" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" :stop-color="data.ringColor||'var(--accent, var(--feige-primary))'" />
            <stop offset="100%" :stop-color="data.ringColorTo||'var(--accent-light, var(--feige-primary-light))'" />
          </linearGradient>
        </defs>
        <circle
          :cx="toNumber(data.size, 120)/2"
          :cy="toNumber(data.size, 120)/2"
          :r="ringRadius"
          :fill="'none'"
          :stroke="data.trackColor||'#e8e8e8'"
          :stroke-width="toNumber(data.strokeWidth, 8)"
        />
        <circle
          :cx="toNumber(data.size, 120)/2"
          :cy="toNumber(data.size, 120)/2"
          :r="ringRadius"
          :fill="'none'"
          :stroke="'url(#ring-grad-' + toNumber(data.size, 120) + ')'"
          :stroke-width="toNumber(data.strokeWidth, 8)"
          :stroke-linecap="'round'"
          :stroke-dasharray="circumference"
          :stroke-dashoffset="dashOffset"
          style="transition:stroke-dashoffset 0.6s ease"
        />
      </svg>
      <div v-if="data.showLabel" style="position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);text-align:center">
        <div :style="{ fontSize:toNumber(data.labelFontSize, 20)+'px', fontWeight:'700', color:data.labelColor||'#333' }">{{ data.labelText || (data.value + '%') }}</div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const ringRadius = computed(() => (toNumber(props.data.size, 120) - toNumber(props.data.strokeWidth, 8)) / 2)
const circumference = computed(() => 2 * Math.PI * ringRadius.value)
const dashOffset = computed(() => {
  const percent = Math.min(100, Math.max(0, (toNumber(props.data.value, 0) / toNumber(props.data.max, 100)) * 100))
  return circumference.value * (1 - percent / 100)
})
</script>
