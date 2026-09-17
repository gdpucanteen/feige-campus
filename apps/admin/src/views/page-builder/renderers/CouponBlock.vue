<template>
  <div :style="couponStyle">
    <div style="flex:0 0 auto;padding:12px 20px;text-align:center;border-right:2px dashed rgba(255,255,255,0.3)">
      <div style="font-size:24px;font-weight:bold">
        ¥{{ data.amount }}
      </div>
      <div style="font-size:11px;opacity:0.8">
        {{ data.unit }}
      </div>
    </div>
    <div style="flex:1;padding:12px">
      <div style="font-size:14px;font-weight:600">
        {{ data.title }}
      </div>
      <div style="font-size:12px;opacity:0.8;margin-top:2px">
        {{ data.desc }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const couponStyle = computed(() => ({
  background: props.data.bgColor || '#ff4d4f',
  color: props.data.textColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 8) + 'px',
  display: 'flex',
  alignItems: 'center',
  overflow: 'hidden',
  opacity: props.data.expired ? 0.5 : 1,
}))
</script>
