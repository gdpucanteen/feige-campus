<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; flex-wrap: wrap">
      <view v-for="(tag, i) in parseList<TagItem>(p.tags)" :key="i" :style="getTagStyle(tag, p)">
        <text>{{ tag.text }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, getTagStyle, parseList } from './composables'
import { computed } from 'vue'

interface TagItem {
  text: string
  color?: string
}

interface TagCloudBlockData {
  tags?: TagItem[] | string
  bgColor?: string
  borderRadius?: number
  textSize?: number
  tagBg?: string
  tagBorder?: boolean
  tagRadius?: number
  gap?: number
}

interface BlockData {
  type?: string
  props?: TagCloudBlockData
}

const props = defineProps<{ block: BlockData; props: TagCloudBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
