<template>
  <div :style="frameStyle">
    <div
      v-for="i in 3"
      :key="i"
      style="display:flex;align-items:center;gap:12px;padding:10px;border-bottom:1px solid #f5f5f5"
    >
      <div style="width:40px;height:40px;border-radius:8px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:18px">📚</div>
      <div style="flex:1">
        <div style="font-size:14px;font-weight:600">{{ t('admin.pageBuilder.blocks.samples.ratingItem') }} {{ i }}</div>
        <div style="font-size:12px;color:#999;margin-top:2px">
          <span style="color:#faad14">★★★★★</span> {{ (4.5 + i * 0.1).toFixed(1) }}{{ t('admin.pageBuilder.blocks.samples.unitScore') }} · {{ i * 28 }}{{ t('admin.pageBuilder.blocks.samples.unitReview') }}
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
</script>
