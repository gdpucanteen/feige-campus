<template>
  <div :style="cardStyle">
    <div style="display:flex;justify-content:space-between;align-items:center">
      <div>
        <div :style="{ fontSize:'14px', color: data.accentColor || '#f59e0b', fontWeight:'600' }">👑 VIP {{ data.level || 1 }}</div>
        <div style="font-size:20px;font-weight:700;margin-top:4px">尊享会员</div>
      </div>
      <div :style="{ fontSize: '36px', color: data.accentColor || '#f59e0b' }">👑</div>
    </div>
    <div v-if="data.showBenefits" style="display:flex;gap:12px;margin-top:16px;font-size:12px;opacity:0.8">
      <span>✓ 无限AI问答</span>
      <span>✓ 专属标识</span>
      <span>✓ 优先客服</span>
    </div>
    <div v-if="data.expireTime" style="font-size:11px;opacity:0.6;margin-top:12px">到期时间: {{ data.expireTime }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const cardStyle = computed(() => ({
  background: `linear-gradient(135deg, ${props.data.bgColor || '#1a1a2e'}, #16213e)`,
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  padding: '20px',
  color: '#fff',
}))
</script>
