<template>
  <div :style="frameStyle">
    <div
      v-for="(step, i) in parsedSteps"
      :key="i"
      :style="{ display: 'flex', gap: '12px', padding: '12px 16px', position: 'relative' }"
    >
      <div :style="stepIconStyle">
        <span v-if="!step.icon">{{ i + 1 }}</span>
        <span
          v-else
          style="font-size:16px"
        >{{ step.icon }}</span>
      </div>
      <div style="flex:1">
        <div style="font-size:14px;font-weight:600">
          {{ step.title }}
        </div>
        <div style="font-size:12px;color:#999;margin-top:2px">
          {{ step.desc }}
        </div>
      </div>
      <div
        v-if="i < parsedSteps.length - 1"
        :style="connectorStyle"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedSteps = computed(() => parseJson(props.data.steps))

const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
}))
const stepIconStyle = computed(() => ({
  width: '32px',
  height: '32px',
  borderRadius: '50%',
  background: props.data.activeColor || 'var(--accent, var(--feige-primary))',
  color: '#fff',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '14px',
  fontWeight: 'bold',
  flexShrink: 0,
}))
const connectorStyle = computed(() => ({
  position: 'absolute' as const,
  left: '32px',
  top: '44px',
  bottom: '-12px',
  width: '2px',
  background: props.data.activeColor || 'var(--accent, var(--feige-primary))',
  opacity: 0.2,
}))
</script>
