<template>
  <div :style="cardStyle">
    <div
      v-if="data.showTitle"
      :style="{ padding: '12px 16px', fontSize: '16px', fontWeight: '600', color: data.titleColor || '#333', borderBottom: '1px solid #f5f5f5' }"
    >
      {{ data.title }}
    </div>
    <div :style="{ padding: toNumber(data.bodyPadding, 12)+'px', fontSize: '14px', color: '#666', lineHeight: 1.6 }">
      {{ data.content }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const cardStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  boxShadow: props.data.shadow ? '0 2px 12px rgba(0,0,0,0.08)' : 'none',
  overflow: 'hidden',
}))
</script>
