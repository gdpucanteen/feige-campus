<template>
  <div :style="frameStyle">
    <div style="display:grid;grid-template-columns:40px repeat(5,1fr);gap:2px;font-size:11px">
      <div style="background:#f5f5f5;padding:6px 0;text-align:center;font-weight:600">{{ t('admin.pageBuilder.blocks.samples.schedulePeriod') }}</div>
      <div
        v-for="day in ['一','二','三','四','五']"
        :key="day"
        :style="{ background: data.accentColor || 'var(--accent, var(--feige-primary))', color:'#fff', padding:'6px 0', textAlign:'center', fontWeight:'600' }"
      >周{{ day }}</div>
      <div
        v-for="n in 15"
        :key="n"
        :style="{ background: n === 1 ? 'var(--accent-soft, rgba(79, 70, 229, 0.10))' : '#f9f9f9', padding:'8px 0', textAlign:'center', color: n === 1 ? (data.accentColor || 'var(--accent, var(--feige-primary))') : '#999' }"
      >{{ n % 3 === 0 ? '📚' : n }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 0) + 'px',
  padding: '8px',
}))
</script>
