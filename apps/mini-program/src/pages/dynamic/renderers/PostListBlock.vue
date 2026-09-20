<template>
  <view :style="getWrapperStyle(p)">
    <!-- BUG-16修复: 数据源 contentApi.getHome 返回的 Content 主键字段是 contentId（无 id），
         此前 item.id 恒为 undefined，goContentDetail 正则校验直接 return，帖子点击无反应 -->
    <view v-for="(item, i) in (postList as PostItem[])" :key="i" :style="getPostItemStyle(p)" hover-class="h-dim" :hover-stay-time="90" @tap="goContentDetail(item.contentId)">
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

// BUG-16修复: Content 实体无 id/summary 字段，主键为 contentId
interface PostItem {
  contentId: string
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
