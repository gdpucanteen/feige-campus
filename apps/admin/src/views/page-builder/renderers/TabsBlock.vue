<template>
  <!-- 标签页 P2-28: 点击切换激活项；容器/标签样式走 schema 包 SSOT -->
  <div :style="containerStyle">
    <div
      v-for="(tab, i) in parsedTabs"
      :key="i"
      :style="itemStyle(i)"
      @click="handleTabClick(i)"
    >
      {{ tab.text }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import type { TableRecord } from '@/api'
import { computeTabsContainerStyle, computeTabItemStyle } from '@feige/page-renderer-schema'
import { parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedTabs = computed(() => parseJson(props.data.tabs))
const containerStyle = computed(() => computeTabsContainerStyle(props.data, 'admin'))
const itemStyle = (index: number) => computeTabItemStyle(props.data, activeTab.value, index, 'admin')

// P2-30: 预览模式下禁用所有交互
const activeTab = ref(0)
const handleTabClick = (i: number) => {
  if (props.preview) return
  activeTab.value = i
}

// 暴露内部状态供测试与父级调试（script setup 默认封闭）
defineExpose({ activeTab, handleTabClick })
</script>
