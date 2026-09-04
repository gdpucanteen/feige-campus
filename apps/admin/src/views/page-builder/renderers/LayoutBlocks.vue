<template>
  <!-- 宫格导航 -->
  <div
    v-if="type === 'grid'"
    :style="gridWrapStyle"
  >
    <div :style="gridStyle">
      <div
        v-for="(item, i) in parsedItems"
        :key="i"
        style="display:flex;flex-direction:column;align-items:center;gap:4px;cursor:pointer;padding:8px 0"
      >
        <span :style="{ fontSize: (Number(data.iconSize)||28)+'px' }">{{ item.icon }}</span>
        <span :style="{ fontSize: (Number(data.textSize)||12)+'px', color: String(data.textColor || '#333') }">{{ item.text }}</span>
      </div>
    </div>
  </div>

  <!-- 分割线 -->
  <div
    v-else-if="type === 'divider'"
    :style="dividerStyle"
  />

  <!-- 间距 -->
  <div
    v-else-if="type === 'spacer'"
    :style="spacerStyle"
  />

  <!-- 标签页 -->
  <div
    v-else-if="type === 'tabs'"
    :style="tabsWrapStyle"
  >
    <div
      v-for="(tab, i) in parsedTabs"
      :key="i"
      :style="tabStyle(i, 0)"
    >
      {{ tab.text }}
    </div>
  </div>

  <!-- 卡片容器 -->
  <div
    v-else-if="type === 'card'"
    :style="cardStyle"
  >
    <div
      v-if="data.showTitle"
      :style="cardTitleStyle"
    >
      {{ data.title }}
    </div>
    <div :style="cardBodyStyle">
      {{ data.content }}
    </div>
  </div>

  <!-- 弹性布局 -->
  <div
    v-else-if="type === 'flex'"
    :style="flexStyle"
  >
    <div
      v-for="(child, i) in parsedChildren"
      :key="i"
      :style="flexChildStyle(child)"
    >
      {{ child.text }}
    </div>
  </div>

  <!-- 公告栏 -->
  <div
    v-else-if="type === 'notice'"
    :style="noticeStyle"
  >
    <span style="font-size:16px">{{ data.icon || '📢' }}</span>
    <span :style="noticeTextStyle">{{ data.text }}</span>
  </div>

  <!-- 搜索栏 -->
  <div
    v-else-if="type === 'search-bar'"
    style="padding:0"
  >
    <div :style="searchBarStyle">
      <span style="font-size:14px">🔍</span>
      <span :style="searchPlaceholderStyle">{{ data.placeholder }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, type CSSProperties } from 'vue'
import type { TableRecord } from '@/api'
import { parseJson, type BlockProps } from './shared'

const { type, data } = defineProps<{
  type: string
  data: BlockProps
}>()

const parsedItems = computed(() => parseJson(data.items))
const parsedChildren = computed(() => parseJson(data.children))
const parsedTabs = computed(() => parseJson(data.tabs))

const gridWrapStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#fff'),
}))

const gridStyle = computed<CSSProperties>(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${data.columns || 4}, 1fr)`,
  gap: '8px',
}))

const dividerStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 1) + 'px',
  background: String(data.color || '#e8e8e8'),
  margin: (Number(data.margin) || 8) + 'px 0',
  borderTop: data.dashed ? `1px dashed ${data.color}` : 'none',
}))

const spacerStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 16) + 'px',
  background: String(data.bgColor || '#f5f5f5'),
}))

const tabsWrapStyle = computed<CSSProperties>(() => ({
  display: 'flex',
  borderBottom: '1px solid #f0f0f0',
  background: String(data.bgColor || '#fff'),
}))

const tabStyle = (_i: number, active: number): CSSProperties => ({
  padding: '12px 16px',
  fontSize: '14px',
  fontWeight: active === 0 ? 'bold' : 'normal',
  color: String(active === 0 ? data.activeColor : data.inactiveColor),
  borderBottom: active === 0 ? `2px solid ${data.activeColor}` : '2px solid transparent',
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})

const cardStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#fff'),
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
  boxShadow: data.shadow ? '0 2px 12px rgba(0,0,0,0.08)' : 'none',
  overflow: 'hidden',
}))

const cardTitleStyle = computed<CSSProperties>(() => ({
  padding: '12px 16px',
  fontSize: '16px',
  fontWeight: '600',
  color: String(data.titleColor || '#333'),
  borderBottom: '1px solid #f5f5f5',
}))

const cardBodyStyle = computed<CSSProperties>(() => ({
  padding: (Number(data.bodyPadding) || 12) + 'px',
  fontSize: '14px',
  color: '#666',
  lineHeight: 1.6,
}))

const flexStyle = computed<CSSProperties>(() => ({
  display: 'flex',
  flexDirection: String(data.direction || 'row') as CSSProperties['flexDirection'],
  justifyContent: String(data.justify || 'flex-start') as CSSProperties['justifyContent'],
  alignItems: String(data.align || 'stretch') as CSSProperties['alignItems'],
  gap: (Number(data.gap) || 8) + 'px',
}))

const flexChildStyle = (child: TableRecord): CSSProperties => {
  const flexVal = Number(child.flex) || 0
  const style: CSSProperties = {
    background: String(child.bgColor || ''),
    padding: '12px 16px',
    borderRadius: '6px',
    fontSize: '13px',
    textAlign: 'center',
  }
  // #133修复: flex=0 时使用固定宽度，支持嵌套子组件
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

const noticeStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#fff7e6'),
  padding: '8px 12px',
  display: 'flex',
  alignItems: 'center',
  gap: '8px',
}))

const noticeTextStyle = computed<CSSProperties>(() => ({
  color: String(data.textColor || '#fa8c16'),
  fontSize: '13px',
  overflow: 'hidden',
  textOverflow: 'ellipsis',
  whiteSpace: 'nowrap',
  flex: 1,
}))

const searchBarStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#f5f5f5'),
  borderRadius: data.shape === 'round' ? '20px' : '4px',
  padding: '8px 16px',
  display: 'flex',
  alignItems: 'center',
  gap: '8px',
}))

const searchPlaceholderStyle = computed<CSSProperties>(() => ({
  color: String(data.textColor || '#999'),
  fontSize: '13px',
}))
</script>
