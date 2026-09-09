<template>
  <div>
    <div
      v-for="(item, i) in parsedItems"
      :key="i"
      :style="rowStyle(i)"
    >
      <div :style="iconStyle">
        {{ item.icon || '📋' }}
      </div>
      <div style="flex:1">
        <div :style="{ fontSize:toNumber(data.textSize, 14)+'px', fontWeight:'600', color:'#333' }">{{ item.text }}</div>
        <div v-if="item.desc" :style="{ fontSize:toNumber(data.descSize, 12)+'px', color:'#999', marginTop:'2px' }">{{ item.desc }}</div>
      </div>
      <span v-if="data.showArrow" style="color:#ccc;font-size:16px">›</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedItems = computed(() => parseJson(props.data.items))

const rowStyle = (index: number) => ({
  display: 'flex',
  alignItems: 'center',
  gap: '12px',
  padding: '12px 16px',
  cursor: 'pointer',
  borderBottom: (props.data.showDivider && index < parsedItems.value.length - 1) ? '1px solid #f5f5f5' : 'none',
})
const iconStyle = {
  width: '36px',
  height: '36px',
  borderRadius: '8px',
  background: '#f5f3ff',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '18px',
  flexShrink: 0,
}
</script>
