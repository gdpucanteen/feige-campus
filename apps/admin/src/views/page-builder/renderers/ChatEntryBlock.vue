<template>
  <div :style="frameStyle">
    <div style="width:44px;height:44px;border-radius:50%;background:linear-gradient(135deg,var(--accent, var(--feige-primary)),var(--accent-light, var(--feige-primary-light)));display:flex;align-items:center;justify-content:center;color:#fff;font-size:20px;flex-shrink:0">
      💬
    </div>
    <div style="flex:1">
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span style="font-size:14px;font-weight:600">{{ t('admin.pageBuilder.blocks.samples.chatTitle') }}</span>
        <el-badge v-if="data.unreadCount" :value="data.unreadCount" type="danger" />
      </div>
      <div style="font-size:12px;color:#999;margin-top:2px">{{ data.previewText || t('admin.pageBuilder.blocks.samples.chatNoMessage') }}</div>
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
  display: 'flex',
  alignItems: 'center',
  gap: '12px',
}))
</script>
