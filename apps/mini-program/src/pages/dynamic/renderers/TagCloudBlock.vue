<template>
  <view :style="{ background: p.bgColor || '#fff', borderRadius: (p.borderRadius || 12) * 2 + 'rpx', padding: (p.paddingTop || 16) * 2 + 'rpx ' + '32rpx' }">
    <scroll-view v-if="p.layout === 'scroll'" scroll-x style="white-space: nowrap">
      <text v-for="(tag, i) in parseList<TagItem>(p.tags)" :key="i"
        :style="getTagStyle(tag, p as Record<string, any>)"
        @tap="tag.url && navigateTo(tag.url)">{{ tag.text }}</text>
    </scroll-view>
    <view v-else style="display: flex; flex-wrap: wrap">
      <text v-for="(tag, i) in parseList<TagItem>(p.tags)" :key="i"
        :style="getTagStyle(tag, p as Record<string, any>)"
        @tap="tag.url && navigateTo(tag.url)">{{ tag.text }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo, getTagStyle } from './composables'
import { computed } from 'vue'

interface TagItem {
  text: string
  url?: string
  color?: string
  bgColor?: string
}

interface TagCloudBlockData {
  bgColor?: string
  borderRadius?: number
  paddingTop?: number
  layout?: string
  tags?: TagItem[] | string
  textSize?: number
  tagBg?: string
  tagBorder?: boolean
  tagRadius?: number
  gap?: number
  [key: string]: string | number | boolean | null | undefined | TagItem[] | TagItem
}

interface BlockData {
  type?: string
  props?: TagCloudBlockData
}

const props = defineProps<{ block: BlockData; props: TagCloudBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
