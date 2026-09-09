<template>
  <div>
    <img
      v-if="data.src"
      :src="data.src"
      :style="imgStyle"
      loading="lazy"
    >
    <div
      v-else
      :style="placeholderStyle"
    >{{ t('请上传图片') }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeImageStyle } from '@feige/page-renderer-schema'
import { toNumber } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const imgStyle = computed(() => computeImageStyle(props.data, 'admin'))
const placeholderStyle = computed(() => ({
  width: props.data.width || '100%',
  height: toNumber(props.data.height, 120) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 8) + 'px',
  background: '#f5f5f5',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  color: '#ccc',
  fontSize: '13px',
}))
</script>
