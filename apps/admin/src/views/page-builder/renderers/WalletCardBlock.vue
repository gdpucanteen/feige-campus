<template>
  <div :style="cardStyle">
    <div style="font-size:13px;opacity:0.8">{{ t('admin.pageBuilder.blocks.samples.walletBalance') }}</div>
    <div style="font-size:32px;font-weight:800;margin-top:4px">¥ 128.50</div>
    <div style="display:flex;gap:16px;margin-top:16px">
      <div>
        <div style="font-size:11px;opacity:0.7">{{ t('admin.pageBuilder.blocks.samples.monthlyIncome') }}</div>
        <div style="font-size:16px;font-weight:600">+¥45.20</div>
      </div>
      <div>
        <div style="font-size:11px;opacity:0.7">{{ t('admin.pageBuilder.blocks.samples.withdrawn') }}</div>
        <div style="font-size:16px;font-weight:600">¥200.00</div>
      </div>
      <div style="margin-left:auto">
        {{ t('提现') }} →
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
  background: `linear-gradient(135deg, ${props.data.accentColor || 'var(--accent, var(--feige-primary))'}, ${props.data.accentColor || 'var(--accent-light, var(--feige-primary-light))'}99)`,
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '20px',
  color: '#fff',
}))
</script>
