<template>
  <div :style="frameStyle">
    <div :style="iconStyle">🤖</div>
    <div style="flex:1">
      <div style="font-size:16px;font-weight:700;color:#333">{{ data.title || t('admin.pageBuilder.blocks.samples.aiChatTitle') }}</div>
      <div style="font-size:13px;color:#999;margin-top:2px">{{ data.desc || t('admin.pageBuilder.blocks.samples.aiChatDesc') }}</div>
    </div>
    <div :style="ctaStyle">
      {{ t('开始对话') }} →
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
  background: props.data.bgColor || 'var(--accent-soft, rgba(79, 70, 229, 0.08))',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '20px',
  display: 'flex',
  alignItems: 'center',
  gap: '16px',
}))
const iconStyle = computed(() => ({
  width: '56px',
  height: '56px',
  borderRadius: '16px',
  background: props.data.accentColor || 'var(--accent-light, var(--feige-primary-light))',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '28px',
  flexShrink: 0,
}))
const ctaStyle = computed(() => ({
  background: props.data.accentColor || 'var(--accent-light, var(--feige-primary-light))',
  color: '#fff',
  borderRadius: '20px',
  padding: '8px 20px',
  fontSize: '13px',
  fontWeight: '600',
  flexShrink: 0,
}))
</script>
