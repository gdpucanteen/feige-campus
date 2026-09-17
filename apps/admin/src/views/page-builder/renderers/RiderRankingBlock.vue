<template>
  <div :style="frameStyle">
    <div style="padding:12px 16px;font-size:16px;font-weight:600;border-bottom:1px solid #f5f5f5">
      🏆 {{ data.title || '骑手排行榜' }}
    </div>
    <div
      v-for="i in 5"
      :key="i"
      style="display:flex;align-items:center;gap:12px;padding:10px 16px"
    >
      <span :style="{ width:'24px',textAlign:'center',fontSize:'16px',fontWeight:'bold',color: i<=3 ? ['#ff4d4f','#fa8c16','#faad14'][i-1] : '#ccc' }">{{ i }}</span>
      <div style="width:32px;height:32px;border-radius:50%;background:var(--accent, var(--feige-primary));display:flex;align-items:center;justify-content:center;color:#fff;font-size:13px">R{{ i }}</div>
      <span style="flex:1;font-size:14px">骑手{{ i }}</span>
      <span style="font-size:13px;color:#ff4d4f;font-weight:600">¥{{ 1000 - i * 80 }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
}))
</script>
