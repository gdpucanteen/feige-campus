<template>
  <view :style="getWrapperStyle(p)">
    <view v-for="(item, i) in (postList as PostItem[])" :key="i" :style="getPostItemStyle(p)" @tap="goContentDetail(item.id)">
      <text style="font-size: 28rpx; font-weight: 600; color: #333">{{ item.title }}</text>
      <text v-if="item.summary" style="font-size: 24rpx; color: #999; display: block; margin-top: 8rpx">{{ item.summary }}</text>
    </view>
    <view v-if="!postList || postList.length === 0" style="text-align: center; padding: 40rpx; color: #ccc">
      <text>暂无内容</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, getPostItemStyle, goContentDetail } from './composables'
import { computed } from 'vue'

interface PostItem {
  id: string
  title: string
  summary?: string
  coverUrl?: string
}

interface PostListBlockData {
  layout?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: PostListBlockData
}

const props = defineProps<{ block: BlockData; props: PostListBlockData; postList: PostItem[] }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
