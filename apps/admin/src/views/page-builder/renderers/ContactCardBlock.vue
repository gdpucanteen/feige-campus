<template>
  <div :style="cardStyle">
    <div style="display:flex;align-items:center;gap:16px">
      <div v-if="data.avatar" style="width:56px;height:56px;border-radius:50%;overflow:hidden;flex-shrink:0;border:2px solid rgba(255,255,255,0.3)">
        <img :src="data.avatar" style="width:100%;height:100%;object-fit:cover" loading="lazy">
      </div>
      <div v-else style="width:56px;height:56px;border-radius:50%;background:rgba(255,255,255,0.2);display:flex;align-items:center;justify-content:center;font-size:22px;font-weight:700;flex-shrink:0">
        {{ (data.name || 'U')[0] }}
      </div>
      <div>
        <div style="font-size:18px;font-weight:700">{{ data.name }}</div>
        <div style="font-size:13px;opacity:0.8;margin-top:2px">{{ data.position }}</div>
      </div>
    </div>
    <div style="margin-top:16px;display:flex;flex-direction:column;gap:8px">
      <div style="display:flex;align-items:center;gap:8px;font-size:13px;opacity:0.9">
        <span>📞</span><span>{{ data.phone }}</span>
      </div>
      <div v-if="data.showEmail && data.email" style="display:flex;align-items:center;gap:8px;font-size:13px;opacity:0.9">
        <span>✉️</span><span>{{ data.email }}</span>
      </div>
      <div v-if="data.showAddress && data.address" style="display:flex;align-items:flex-start;gap:8px;font-size:13px;opacity:0.9">
        <span>📍</span><span>{{ data.address }}</span>
      </div>
    </div>
    <div v-if="data.showCallButton" style="margin-top:16px">
      <button style="width:100%;padding:10px;border:none;border-radius:8px;background:rgba(255,255,255,0.2);color:#fff;font-size:14px;font-weight:600;cursor:pointer;backdrop-filter:blur(4px)">
        📞 {{ t('admin.pageBuilder.blocks.samples.callPhone') }}
      </button>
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
  background: `linear-gradient(135deg, ${props.data.gradientFrom || '#667eea'}, ${props.data.gradientTo || '#764ba2'})`,
  borderRadius: toNumber(props.data.borderRadius, 16) + 'px',
  padding: toNumber(props.data.paddingTop, 20) + 'px 16px',
  color: '#fff',
  overflow: 'hidden',
}))
</script>
