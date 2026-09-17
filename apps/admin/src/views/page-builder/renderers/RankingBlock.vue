<template>
  <div :style="rankingStyle">
    <div style="padding:12px 16px;font-size:16px;font-weight:600;border-bottom:1px solid #f5f5f5">
      {{ data.title }}
    </div>
    <div
      v-for="i in limit"
      :key="i"
      style="display:flex;align-items:center;gap:12px;padding:10px 16px"
    >
      <span :style="{ width:'24px', textAlign:'center', fontSize:'16px', fontWeight:'bold', color: i<=3 ? ['#ff4d4f','#fa8c16','#faad14'][i-1] : '#ccc' }">{{ i }}</span>
      <div
        v-if="data.showAvatar"
        :style="{ width:'32px',height:'32px',borderRadius:'50%',background:'var(--accent, var(--feige-primary))',display:'flex',alignItems:'center',justifyContent:'center',color:'#fff',fontSize:'13px' }"
      >
        U{{ i }}
      </div>
      <span style="flex:1;font-size:14px">{{ t('用户') }}{{ i }}</span>
      <span
        v-if="data.showScore"
        style="font-size:13px;color:var(--accent, var(--feige-primary));font-weight:600"
      >{{ 1000 - i * 50 }}分</span>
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

// 修复 A1: 运算符优先级BUG — 显式拆分 limit 归一与 5 条截断
const limit = computed(() => {
  const raw = Number(props.data.limit) || 10
  return raw > 5 ? 5 : raw
})

const rankingStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
}))
</script>
