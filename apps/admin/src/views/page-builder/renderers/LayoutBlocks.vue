<template>
  <!-- 宫格导航 -->
  <div
    v-if="type === 'grid'"
    :style="{ background: data.bgColor || '#fff' }"
  >
    <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${data.columns||4}, 1fr)`, gap: '8px' }">
      <div
        v-for="(item, i) in parsedItems"
        :key="i"
        style="display:flex;flex-direction:column;align-items:center;gap:4px;cursor:pointer;padding:8px 0"
      >
        <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ item.icon }}</span>
        <span :style="{ fontSize: (data.textSize||12)+'px', color: data.textColor || '#333' }">{{ item.text }}</span>
      </div>
    </div>
  </div>

  <!-- 分割线 -->
  <div
    v-else-if="type === 'divider'"
    :style="{ height: (data.height||1)+'px', background: data.color || '#e8e8e8', margin: (data.margin||8)+'px 0', borderTop: data.dashed ? `1px dashed ${data.color}` : 'none', borderBottom: data.dashed ? 'none' : 'none' }"
  />

  <!-- 间距 -->
  <div
    v-else-if="type === 'spacer'"
    :style="{ height: (data.height||16)+'px', background: data.bgColor || '#f5f5f5' }"
  />

  <!-- 标签页 -->
  <div
    v-else-if="type === 'tabs'"
    :style="{ display: 'flex', borderBottom: '1px solid #f0f0f0', background: data.bgColor || '#fff' }"
  >
    <div
      v-for="(tab, i) in parsedTabs"
      :key="i"
      :style="tabStyle(data, i, 0)"
    >
      {{ tab.text }}
    </div>
  </div>

  <!-- 卡片容器 -->
  <div
    v-else-if="type === 'card'"
    :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px', boxShadow: data.shadow ? '0 2px 12px rgba(0,0,0,0.08)' : 'none', overflow: 'hidden' }"
  >
    <div
      v-if="data.showTitle"
      :style="{ padding: '12px 16px', fontSize: '16px', fontWeight: '600', color: data.titleColor || '#333', borderBottom: '1px solid #f5f5f5' }"
    >
      {{ data.title }}
    </div>
    <div :style="{ padding: (data.bodyPadding||12)+'px', fontSize: '14px', color: '#666', lineHeight: 1.6 }">
      {{ data.content }}
    </div>
  </div>

  <!-- 弹性布局 -->
  <div
    v-else-if="type === 'flex'"
    :style="{ display: 'flex', flexDirection: data.direction, justifyContent: data.justify, alignItems: data.align, gap: (data.gap||8)+'px' }"
  >
    <div
      v-for="(child, i) in parsedChildren"
      :key="i"
      :style="{ background: child.bgColor, padding: '12px 16px', borderRadius: '6px', fontSize: '13px', flex: 1, textAlign: 'center' }"
    >
      {{ child.text }}
    </div>
  </div>

  <!-- 公告栏 -->
  <div
    v-else-if="type === 'notice'"
    :style="{ background: data.bgColor || '#fff7e6', padding: '8px 12px', display: 'flex', alignItems: 'center', gap: '8px' }"
  >
    <span style="font-size:16px">{{ data.icon || '📢' }}</span>
    <span :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', flex: 1 }">{{ data.text }}</span>
  </div>

  <!-- 搜索栏 -->
  <div
    v-else-if="type === 'search-bar'"
    style="padding:0"
  >
    <div :style="{ background: data.bgColor || '#f5f5f5', borderRadius: data.shape === 'round' ? '20px' : '4px', padding: '8px 16px', display: 'flex', alignItems: 'center', gap: '8px' }">
      <span style="font-size:14px">🔍</span>
      <span :style="{ color: data.textColor || '#999', fontSize: '13px' }">{{ data.placeholder }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { parseJson, type BlockProps } from './shared'

const { type, data } = defineProps<{
  type: string
  data: BlockProps
}>()

const parsedItems = computed(() => parseJson(data.items))
const parsedChildren = computed(() => parseJson(data.children))
const parsedTabs = computed(() => parseJson(data.tabs))

const tabStyle = (d: TableRecord, _i: number, active: number) => ({
  padding: '12px 16px',
  fontSize: '14px',
  fontWeight: active === 0 ? 'bold' : 'normal',
  color: active === 0 ? d.activeColor : d.inactiveColor,
  borderBottom: active === 0 ? `2px solid ${d.activeColor}` : '2px solid transparent',
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})
</script>
