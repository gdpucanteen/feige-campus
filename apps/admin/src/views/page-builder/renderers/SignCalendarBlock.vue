<template>
  <div :style="frameStyle">
    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px">
      <span style="font-size:16px;font-weight:600">✅ {{ t('admin.pageBuilder.blocks.samples.dailyCheckIn') }}</span>
      <span style="font-size:13px;color:#999">{{ t('admin.pageBuilder.blocks.samples.continuous') }} {{ data.continuousDays || 0 }} {{ t('admin.pageBuilder.blocks.samples.unitDay') }}</span>
    </div>
    <div style="display:flex;gap:6px;justify-content:center">
      <div
        v-for="i in (data.totalDays || 7)"
        :key="i"
        :style="{ width:'36px',height:'36px',borderRadius:'50%',display:'flex',alignItems:'center',justifyContent:'center',fontSize:'12px',fontWeight:'600', background: i <= 3 ? (data.accentColor || '#10b981') : '#f0f0f0', color: i <= 3 ? '#fff' : '#999' }"
      >{{ i <= 3 ? '✓' : i }}</div>
    </div>
    <div style="text-align:center;margin-top:12px;font-size:12px;color:#999">{{ t('签到 7 天可获得额外奖励') }}</div>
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
