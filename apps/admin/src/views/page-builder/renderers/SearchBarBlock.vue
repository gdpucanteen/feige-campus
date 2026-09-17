<template>
  <div style="padding:0">
    <div
      :style="barStyle"
      @click="handleSearchClick"
    >
      <span style="font-size:14px">🔍</span>
      <span :style="{ color: data.textColor || '#999', fontSize: '13px' }">{{ data.placeholder }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeSearchBarStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const barStyle = computed(() => ({
  ...computeSearchBarStyle(props.data, 'admin'),
  cursor: !props.preview && props.data.actionType === 'navigate' ? 'pointer' : 'default',
}))

// P2-32: 点击交互（admin 预览环境仅提示，小程序端执行真实路由跳转）
const handleSearchClick = () => {
  if (props.preview) return
  if (props.data.actionType === 'navigate' && props.data.actionUrl) {
    console.warn('[search-bar] navigate to:', props.data.actionUrl)
  }
}

// 暴露内部方法供测试与父级调试（script setup 默认封闭）
defineExpose({ handleSearchClick })
</script>
