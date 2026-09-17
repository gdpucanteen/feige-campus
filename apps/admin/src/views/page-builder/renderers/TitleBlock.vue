<template>
  <div>
    <div :style="titleStyle">
      {{ data.content }}
    </div>
    <div
      v-if="data.subTitle"
      :style="{ fontSize: '13px', color: data.subColor, marginTop: '4px', textAlign: data.textAlign }"
    >
      {{ data.subTitle }}
    </div>
    <div
      v-if="data.showDivider"
      :style="{ height: '1px', background: data.dividerColor, marginTop: '8px' }"
    />
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeTextStyle, toUnit } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

// 标题主行复用文本样式计算（fontSize 默认 20 与 schema 默认一致由 props 提供）
const titleStyle = computed(() => {
  const base = computeTextStyle({ ...props.data, paddingTop: 0, fontSize: props.data.fontSize ?? 20 }, 'admin')
  const style = { ...base } as Record<string, string | number>
  delete style.padding
  style.fontSize = toUnit(Number(props.data.fontSize) || 20, 'admin')
  style.fontWeight = props.data.fontWeight || 'bold'
  return style
})
</script>
