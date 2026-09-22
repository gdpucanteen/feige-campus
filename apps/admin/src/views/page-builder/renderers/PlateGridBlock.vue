<template>
  <div :style="frameStyle">
    <div :style="gridStyle">
      <div
        v-for="i in 6"
        :key="i"
        style="text-align:center"
      >
        <div style="width:48px;height:48px;border-radius:12px;background:linear-gradient(135deg,#667eea,#764ba2);margin:0 auto;display:flex;align-items:center;justify-content:center;font-size:24px">
          {{ ['🏫','📚','🎮','🍕','🏃','🎵'][i-1] }}
        </div>
        <div style="font-size:12px;margin-top:4px;font-weight:600">{{ t('admin.pageBuilder.blocks.samples.plate') }}{{ i }}</div>
        <div v-if="data.showPostNum" style="font-size:10px;color:#999">{{ i * 123 }}帖</div>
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
  padding: '12px',
}))
const gridStyle = computed(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${toNumber(props.data.columns, 3)}, 1fr)`,
  gap: '12px',
}))
</script>
