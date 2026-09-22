<template>
  <div :style="frameStyle">
    <div style="font-size:18px;font-weight:700;margin-bottom:8px">{{ t('邀好友 赚积分') }}</div>
    <div style="font-size:13px;color:#999;margin-bottom:16px">{{ t('每邀请一位好友注册，双方各得 500 积分') }}</div>
    <div v-if="data.showQrcode" style="width:120px;height:120px;margin:0 auto;background:#f5f5f5;border-radius:12px;display:flex;align-items:center;justify-content:center;font-size:36px;color:#999;border:1px solid #e8e8e8">
      📱
    </div>
    <div :style="codeStyle">
      {{ t('admin.pageBuilder.blocks.samples.inviteCodeLabel') }}: {{ data.inviteCode || 'XXXXXX' }}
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
  padding: '20px',
  textAlign: 'center' as const,
}))
const codeStyle = computed(() => ({
  background: props.data.accentColor || 'var(--accent, var(--feige-primary))',
  color: '#fff',
  borderRadius: '8px',
  padding: '10px 20px',
  fontSize: '14px',
  fontWeight: '600',
  marginTop: '16px',
  display: 'inline-block',
}))
</script>
