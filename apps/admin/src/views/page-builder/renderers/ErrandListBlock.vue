<template>
  <div style="padding:8px">
    <div style="display:flex;gap:8px;flex-direction:column">
      <div
        v-for="i in 3"
        :key="i"
        style="background:#fff;border-radius:8px;padding:12px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
      >
        <div style="display:flex;justify-content:space-between;align-items:center">
          <span style="font-size:13px;color:#666">📦 {{ t('admin.pageBuilder.blocks.samples.errandOrderNo') }} #{{ 1000 + i }}</span>
          <el-tag size="small" type="warning">{{ t('admin.pageBuilder.blocks.samples.errandPending') }}</el-tag>
        </div>
        <div style="font-size:14px;margin-top:6px">{{ t('admin.pageBuilder.blocks.samples.errandSamples') }}</div>
        <div style="display:flex;justify-content:space-between;margin-top:8px">
          <span style="font-size:12px;color:#999">👤 {{ t('用户') }}{{ i }}</span>
          <span style="font-size:15px;color:#ff4d4f;font-weight:bold">¥{{ i * 5 + 3 }}</span>
        </div>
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
