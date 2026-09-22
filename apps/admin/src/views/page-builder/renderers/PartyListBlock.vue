<template>
  <div style="padding:8px">
    <div
      v-for="i in 3"
      :key="i"
      style="background:#fff;border-radius:8px;padding:12px;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
    >
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span style="font-size:14px;font-weight:600">🎉 {{ t('admin.pageBuilder.blocks.samples.partyItem') }} {{ i }}</span>
        <el-tag size="small" type="success">{{ t('admin.pageBuilder.blocks.samples.partyRecruiting') }}</el-tag>
      </div>
      <div style="font-size:12px;color:#999;margin-top:4px">{{ t('admin.pageBuilder.blocks.samples.partySamples') }}</div>
      <div style="display:flex;gap:12px;margin-top:8px;font-size:12px;color:#999">
        <span>🕐 {{ t('admin.pageBuilder.blocks.samples.thisWeekend') }}</span>
        <span>📍 {{ t('admin.pageBuilder.blocks.samples.gymnasium') }}</span>
        <span>👥 {{ i * 3 }}/{{ i * 5 }}{{ t('admin.pageBuilder.blocks.samples.unitPeople') }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()
void props
</script>
