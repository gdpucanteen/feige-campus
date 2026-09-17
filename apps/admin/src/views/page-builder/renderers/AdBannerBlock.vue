<template>
  <div>
    <div
      v-if="data.src"
      :style="withImageStyle"
    >
      <img
        :src="data.src"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      >
    </div>
    <div
      v-else
      :style="placeholderStyle"
    >{{ t('广告位') }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const frameBase = computed(() => ({
  height: toNumber(props.data.height, 80) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
}))
const withImageStyle = computed(() => ({ ...frameBase.value, overflow: 'hidden' }))
const placeholderStyle = computed(() => ({
  ...frameBase.value,
  background: 'linear-gradient(135deg, #667eea, #764ba2)',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  color: '#fff',
  fontSize: '14px',
}))
</script>
