<template>
  <div :style="flexStyle">
    <div
      v-for="(child, i) in parsedChildren"
      :key="i"
      :style="flexChildStyle(child)"
    >
      {{ child.text }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { CSSProperties } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedChildren = computed(() => parseJson(props.data.children))

const flexStyle = computed(() => ({
  display: 'flex',
  flexDirection: props.data.direction,
  justifyContent: props.data.justify,
  alignItems: props.data.align,
  gap: toNumber(props.data.gap, 8) + 'px',
}))

// #133修复: flex 子元素支持 flex/width/height/align 属性
const flexChildStyle = (child: TableRecord): CSSProperties => {
  const flexVal = Number(child.flex) || 0
  const style: CSSProperties = {
    background: String(child.bgColor || ''),
    padding: '12px 16px',
    borderRadius: '6px',
    fontSize: '13px',
    textAlign: 'center',
  }
  if (flexVal > 0) {
    style.flex = flexVal
  } else {
    style.flex = '0 0 auto'
    const w = Number(child.width)
    if (w > 0) style.width = w + 'px'
  }
  const h = Number(child.height)
  if (h > 0) style.height = h + 'px'
  if (child.align) {
    style.alignSelf = String(child.align) as CSSProperties['alignSelf']
  }
  return style
}
</script>
