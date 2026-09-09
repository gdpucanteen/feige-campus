<template>
  <!-- P2-33: position 空值保护；画布内为 in-flow 预览（真实端 fixed 定位见小程序 FloatButtonBlock） -->
  <div>
    <div :style="{ position: 'relative', display: 'flex', justifyContent: (data.position || '').includes('right') ? 'flex-end' : 'flex-start' }">
      <div :style="btnStyle">
        {{ data.icon || '➕' }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toUnit } from '@feige/page-renderer-schema'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const btnStyle = computed(() => {
  const size = toUnit(toNumber(props.data.size, 48), 'admin')
  return {
    width: size,
    height: size,
    borderRadius: '50%',
    background: props.data.bgColor,
    color: props.data.textColor,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    fontSize: toNumber(props.data.size, 48) * 0.5 + 'px',
    boxShadow: '0 4px 12px rgba(0,0,0,0.2)',
  }
})
</script>
