<template>
  <div :style="cardStyle">
    <div :style="layoutStyle">
      <div :style="iconStyle">
        {{ data.icon || '📊' }}
      </div>
      <div :style="bodyStyle">
        <div :style="{ fontSize:'12px', opacity:0.8, color:data.textColor||'#fff' }">{{ data.label }}</div>
        <div style="display:flex;align-items:baseline;gap:4px;justify-content:flex-start">
          <span :style="{ fontSize:'28px', fontWeight:'800', color:data.textColor||'#fff' }">{{ data.value }}</span>
          <span :style="{ fontSize:'13px', opacity:0.7, color:data.textColor||'#fff' }">{{ data.unit }}</span>
        </div>
        <div v-if="data.trendType !== 'none' && data.trend" :style="{ fontSize:'12px', marginTop:'2px', color: data.trendType === 'up' ? '#4ade80' : '#f87171' }">
          {{ data.trendType === 'up' ? '↑' : '↓' }} {{ data.trend }}%
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, type CSSProperties } from 'vue'
import type { TableRecord } from '@/api'
import { computeStatCardStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const cardStyle = computed(() => computeStatCardStyle(props.data, 'admin'))
const layoutStyle = computed<CSSProperties>(() => ({
  display: 'flex',
  alignItems: 'center',
  gap: '16px',
  flexDirection: props.data.layout === 'vertical' ? 'column' : 'row',
}))
const iconStyle = {
  width: '48px',
  height: '48px',
  borderRadius: '12px',
  background: 'rgba(255,255,255,0.2)',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '24px',
  flexShrink: 0,
}
const bodyStyle = computed<CSSProperties>(() => ({
  flex: 1,
  textAlign: props.data.layout === 'vertical' ? 'center' : 'left',
}))
</script>
