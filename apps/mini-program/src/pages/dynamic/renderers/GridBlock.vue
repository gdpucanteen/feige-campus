<template>
  <view :style="getWrapperStyle(p)">
    <view :style="{ display: 'grid', gridTemplateColumns: `repeat(${toPositiveInt(p.columns, 4, 6)}, 1fr)`, gap: '16rpx' }">
      <view v-for="(item, i) in parseList<GridItem>(p.items)" :key="i" style="display: flex; flex-direction: column; align-items: center" hover-class="h-dim" :hover-stay-time="90" @tap="navigateTo(item.url || '')">
        <!-- P0修复: 兼容 emoji 文本和图片URL两种 icon 格式 -->
        <text v-if="isEmoji(item.icon)" style="font-size: 56rpx; line-height: 64rpx">{{ item.icon }}</text>
        <image v-else-if="item.icon" :src="item.icon" :style="{ width: (toNumber(p.iconSize, 28)) * 2 + 'rpx', height: (toNumber(p.iconSize, 28)) * 2 + 'rpx' }" />
        <text :style="{ fontSize: (toNumber(p.textSize, 12)) * 2 + 'rpx', color: p.textColor || '#666', marginTop: '8rpx', textAlign: 'center' }">{{ item.text }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, parseList, navigateTo, toPositiveInt, toNumber } from './composables'
import { computed } from 'vue'

interface GridItem {
  icon?: string
  text?: string
  url?: string
}

interface GridBlockData {
  items?: GridItem[] | string
  columns?: number
  iconSize?: number
  textSize?: number
  textColor?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: GridBlockData
}

const props = defineProps<{ block: BlockData; props: GridBlockData }>()
const p = computed(() => props.props || props.block?.props || {})

// P0修复: 判断 icon 是 emoji 文本还是图片URL
function isEmoji(icon?: string): boolean {
  if (!icon) return false
  // emoji 文本通常不以 http 开头且长度短
  if (icon.startsWith('http') || icon.startsWith('//') || icon.startsWith('/')) return false
  return true
}
</script>
