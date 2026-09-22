<template>
  <div :style="cardStyle">
    <div :style="imageStyle">
      <img
        v-if="data.image"
        :src="data.image"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      >
      <span v-else>🎯</span>
    </div>
    <div style="padding:12px 16px">
      <div style="font-size:16px;font-weight:600;margin-bottom:4px">
        {{ data.title }}
      </div>
      <div style="font-size:13px;color:#999;line-height:1.5;margin-bottom:8px">
        {{ data.desc }}
      </div>
      <div style="display:flex;gap:12px;font-size:12px;color:#999">
        <span v-if="data.startTime">🕐 {{ data.startTime }}</span>
        <span v-if="data.location">📍 {{ data.location }}</span>
      </div>
      <div style="margin-top:8px;font-size:12px;color:var(--accent, var(--feige-primary))">
        {{ t('admin.pageBuilder.blocks.samples.activityJoined') }} {{ data.joinCount || 0 }} {{ t('admin.pageBuilder.blocks.samples.unitPeople') }}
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

const cardStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  overflow: 'hidden',
  boxShadow: '0 2px 12px rgba(0,0,0,0.08)',
}))
const imageStyle = {
  height: '140px',
  background: '#f5f5f5',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '32px',
  color: '#ccc',
}
</script>
