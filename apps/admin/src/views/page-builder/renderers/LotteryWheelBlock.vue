<template>
  <div :style="frameStyle">
    <div style="font-size:18px;font-weight:700;margin-bottom:12px">{{ data.title || '幸运抽奖' }}</div>
    <div style="display:grid;grid-template-columns:repeat(3,1fr);gap:6px;max-width:200px;margin:0 auto">
      <div
        v-for="i in 9"
        :key="i"
        :style="{ padding:'12px 4px', borderRadius:'8px', background: i===5 ? '#ff4d4f' : '#fff', color: i===5 ? '#fff' : '#666', fontSize:'12px', fontWeight: i===5 ? '700' : '400', border:'1px solid #ffe0b2' }"
      >{{ i === 5 ? '🎉' : `奖品${i}` }}</div>
    </div>
    <div style="margin-top:12px;font-size:12px;color:#999">已有 {{ data.participantCount || 0 }} 人参与</div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff7e6',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '16px',
  textAlign: 'center' as const,
}))
</script>
