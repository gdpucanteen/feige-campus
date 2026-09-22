<template>
  <div :style="frameStyle">
    <div :style="gridStyle">
      <div
        v-for="i in 4"
        :key="i"
        style="background:#f9f9f9;border-radius:8px;overflow:hidden"
      >
        <div style="height:80px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:28px">🎁</div>
        <div style="padding:8px">
          <div style="font-size:13px;font-weight:600">{{ t('admin.pageBuilder.blocks.samples.exchangeItem') }} {{ i }}</div>
          <div style="display:flex;justify-content:space-between;margin-top:4px">
            <span style="font-size:14px;color:var(--accent, var(--feige-primary));font-weight:bold">{{ i * 500 }} {{ t('admin.pageBuilder.blocks.points') }}</span>
            <span style="font-size:11px;color:#999">{{ t('admin.pageBuilder.blocks.samples.stock') }} {{ 20 - i * 3 }}</span>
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

const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '8px',
}))
const gridStyle = computed(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${toNumber(props.data.columns, 2)}, 1fr)`,
  gap: '8px',
}))
</script>
