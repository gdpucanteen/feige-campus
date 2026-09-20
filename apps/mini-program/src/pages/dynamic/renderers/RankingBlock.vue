<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; align-items: center; gap: 24rpx">
      <view class="medal medal--xs medal--star"><view class="fi fi--md fi-trophy" /></view>
      <text style="font-size: 30rpx; font-weight: 600; color: #333">{{ p.title || '排行榜' }}</text>
    </view>
    <view v-for="(item, i) in parseList<RankItem>(p.items)" :key="i" style="display: flex; align-items: center; padding: 16rpx 0; border-bottom: 1rpx solid #f5f5f5">
      <text :style="{ fontSize: '28rpx', fontWeight: 'bold', color: i < 3 ? '#ff4d4f' : '#999', width: '60rpx' }">{{ i + 1 }}</text>
      <text style="flex: 1; font-size: 26rpx; color: #333">{{ item.name }}</text>
      <text style="font-size: 26rpx; color: #4f46e5">{{ item.value }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, parseList } from './composables'
import { computed } from 'vue'

interface RankItem {
  name: string
  value: string | number
}

interface RankingBlockData {
  title?: string
  items?: RankItem[] | string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: RankingBlockData
}

const props = defineProps<{ block: BlockData; props: RankingBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
