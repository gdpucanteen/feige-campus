<template>
  <div style="padding:8px">
    <div :style="gridStyle">
      <div
        v-for="i in 4"
        :key="i"
        style="background:#fff;border-radius:8px;overflow:hidden;box-shadow:0 1px 4px rgba(0,0,0,0.06)"
      >
        <div style="height:90px;background:#f5f5f5;display:flex;align-items:center;justify-content:center;font-size:24px">📦</div>
        <div style="padding:8px">
          <div style="font-size:13px;font-weight:600">{{ t('admin.pageBuilder.blocks.samples.secondhandItem') }} {{ i }}</div>
          <div style="display:flex;justify-content:space-between;margin-top:4px">
            <span style="font-size:14px;color:#ff4d4f;font-weight:bold">¥{{ i * 29 }}</span>
            <span style="font-size:11px;color:#999">{{ t('admin.pageBuilder.blocks.samples.seller') }}{{ i }}</span>
          </div>
        </div>
      </div>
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

const gridStyle = computed(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${toNumber(props.data.columns, 2)}, 1fr)`,
  gap: '8px',
}))
</script>
