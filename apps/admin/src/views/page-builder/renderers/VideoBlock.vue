<template>
  <div
    :style="frameStyle"
  >
    <span
      v-if="!data.src"
      style="color:#666;font-size:13px"
    >{{ t('请输入视频地址') }}</span>
    <video
      v-else
      :src="data.src"
      :poster="data.poster"
      :controls="data.controls"
      :loop="data.loop"
      style="width:100%;height:100%;object-fit:cover"
      loading="lazy"
    />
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
  height: toNumber(props.data.height, 200) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 8) + 'px',
  overflow: 'hidden',
  background: '#000',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
}))
</script>
