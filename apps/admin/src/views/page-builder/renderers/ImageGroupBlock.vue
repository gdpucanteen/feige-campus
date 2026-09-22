<template>
  <div>
    <div
      v-if="data.layout === 'grid'"
      :style="gridStyle"
    >
      <div
        v-for="(item, i) in parsedImages"
        :key="i"
        :style="cellStyle"
      >
        <img
          v-if="item.src"
          :src="item.src"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
        <div
          v-else
          style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:12px"
        >
          {{ t('admin.pageBuilder.blocks.image') }}{{ i+1 }}
        </div>
      </div>
    </div>
    <div
      v-else
      :style="scrollStyle"
    >
      <div
        v-for="(item, i) in parsedImages"
        :key="i"
        :style="scrollCellStyle"
      >
        <img
          v-if="item.src"
          :src="item.src"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeImageGroupGridStyle } from '@feige/page-renderer-schema'
import { toNumber, parseJson } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedImages = computed(() => parseJson(props.data.images))
const gridStyle = computed(() => computeImageGroupGridStyle(props.data, 'admin'))
const cellStyle = computed(() => ({
  height: toNumber(props.data.height, 100) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 8) + 'px',
  overflow: 'hidden',
  background: '#f5f5f5',
}))
const scrollStyle = computed(() => ({
  display: 'flex',
  gap: toNumber(props.data.gap, 8) + 'px',
  overflowX: 'auto' as const,
}))
const scrollCellStyle = computed(() => ({
  minWidth: toNumber(props.data.height, 100) + 'px',
  height: toNumber(props.data.height, 100) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 8) + 'px',
  overflow: 'hidden',
  background: '#f5f5f5',
}))
</script>
