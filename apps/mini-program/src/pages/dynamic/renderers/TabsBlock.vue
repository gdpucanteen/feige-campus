<template>
  <view :style="getTabsContainerStyle(p)">
    <view v-for="(tab, i) in parseList<TabItem>(p.tabs)" :key="i"
      :style="getTabItemStyle(p, block.id, i, activeTabs)"
      hover-class="h-dim" :hover-stay-time="90" @tap="onTabTap(i, tab)">{{ tab.text }}</view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo, getTabsContainerStyle, getTabItemStyle } from './composables'
import { computed } from 'vue'

interface TabItem {
  text: string
  url?: string
}

interface TabsBlockData {
  tabs?: TabItem[] | string
  bgColor?: string
  activeColor?: string
  textColor?: string
  textSize?: number
  borderRadius?: number
}

interface BlockData {
  id: string
  type?: string
  props?: TabsBlockData
}

const emit = defineEmits<{
  (e: 'tab-change', blockId: string, tabIndex: number): void
}>()

const props = defineProps<{ block: BlockData; props: TabsBlockData; activeTabs: Record<string, number> }>()
const p = computed(() => props.props || props.block?.props || {})

const onTabTap = (index: number, tab: TabItem) => {
  emit('tab-change', props.block.id, index)
  if (tab.url) navigateTo(tab.url)
}
</script>
