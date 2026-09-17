<template>
  <div :style="headerStyle">
    <span v-if="data.showIcon" :style="{ fontSize:toNumber(data.iconSize, 40)+'px' }">{{ data.icon || '🍲' }}</span>
    <div :style="{ textAlign:data.textAlign||'left', flex:1 }">
      <div :style="{ fontSize:toNumber(data.titleSize, 24)+'px', fontWeight:'800', color:data.textColor||'#fff', lineHeight:1.3 }">{{ data.title }}</div>
      <div v-if="data.subtitle" :style="{ fontSize:toNumber(data.subtitleSize, 14)+'px', color:data.textColor||'#fff', opacity:0.8, marginTop:'4px' }">{{ data.subtitle }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const headerStyle = computed(() => ({
  background: `linear-gradient(135deg, ${props.data.gradientFrom || '#667eea'}, ${props.data.gradientTo || '#764ba2'})`,
  height: toNumber(props.data.height, 120) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 0) + 'px',
  display: 'flex',
  alignItems: 'center',
  padding: '0 20px',
  gap: '16px',
  overflow: 'hidden',
}))
</script>
