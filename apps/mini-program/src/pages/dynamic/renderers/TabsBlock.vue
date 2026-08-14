<template>
  <view :style="getTabsContainerStyle(props)">
    <view v-for="(tab, i) in parseList(props.tabs)" :key="i"
      :style="getTabItemStyle(props, block.id, i, activeTabs)"
      @tap="onTabTap(i, tab)">{{ tab.text }}</view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo, getTabsContainerStyle, getTabItemStyle } from './composables'

const emit = defineEmits<{
  (e: 'tab-change', blockId: string, tabIndex: number): void
}>()

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any>; activeTabs: Record<string, number> }>()

const onTabTap = (index: number, tab: { url?: string }) => {
  emit('tab-change', props.block.id, index)
  if (tab.url) navigateTo(tab.url)
}
</script>
