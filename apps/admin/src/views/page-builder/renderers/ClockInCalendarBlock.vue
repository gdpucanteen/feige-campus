<template>
  <div :style="frameStyle">
    <div style="font-size:16px;font-weight:600;margin-bottom:12px">📅 {{ t('admin.pageBuilder.blocks.samples.clockInCalendar') }}</div>
    <div style="display:grid;grid-template-columns:repeat(7,1fr);gap:4px;text-align:center">
      <div
        v-for="d in 28"
        :key="d"
        :style="{ padding:'6px 0', borderRadius:'4px', fontSize:'12px', background: d % 3 === 0 ? (data.accentColor || 'var(--accent, var(--feige-primary))') : '#f5f5f5', color: d % 3 === 0 ? '#fff' : '#666', fontWeight: d % 3 === 0 ? 'bold' : 'normal' }"
      >{{ d }}</div>
    </div>
    <div style="margin-top:12px;text-align:center;font-size:13px;color:#666">
      🔥 {{ t('admin.pageBuilder.blocks.samples.continuousCheckIn') }} {{ data.continuousDays || 0 }} {{ t('admin.pageBuilder.blocks.samples.unitDay') }}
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
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '16px',
}))
</script>
