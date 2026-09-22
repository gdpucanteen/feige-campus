<template>
  <div :style="frameStyle">
    <div style="font-size:48px;margin-bottom:8px">💕</div>
    <div style="font-size:18px;font-weight:700;color:#333">{{ data.title || t('admin.pageBuilder.blocks.samples.sevenDayTitle') }}</div>
    <div style="font-size:13px;color:#999;margin-top:4px">{{ data.desc || t('admin.pageBuilder.blocks.samples.sevenDayDesc') }}</div>
    <div :style="ctaStyle">
      {{ t('立即匹配') }} →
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
  background: props.data.bgColor || '#fdf2f8',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '20px',
  textAlign: 'center' as const,
}))
const ctaStyle = computed(() => ({
  background: props.data.accentColor || '#ec4899',
  color: '#fff',
  borderRadius: '20px',
  padding: '8px 24px',
  fontSize: '14px',
  fontWeight: '600',
  display: 'inline-block',
  marginTop: '12px',
}))
</script>
