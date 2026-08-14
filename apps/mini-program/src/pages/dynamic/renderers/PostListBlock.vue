<template>
  <view :style="{ background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor : '#f5f5f5' }">
    <view v-for="item in postList" :key="item.contentId"
      :style="getPostItemStyle(props)"
      @tap="goContentDetail(item.contentId)">
      <view v-if="props.showAuthor" style="display: flex; align-items: center; margin-bottom: 16rpx">
        <view style="width: 48rpx; height: 48rpx; border-radius: 50%; background: linear-gradient(135deg, #667eea, #764ba2); display: flex; align-items: center; justify-content: center; color: #fff; font-size: 22rpx">
          {{ item.nickName?.[0] || 'U' }}
        </view>
        <text style="font-size: 24rpx; color: #666; margin-left: 12rpx">{{ item.nickName }}</text>
      </view>
      <view style="display: flex; gap: 16rpx">
        <view style="flex: 1">
          <text style="font-size: 30rpx; font-weight: 600; display: -webkit-box; -webkit-line-clamp: 2; line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;">{{ item.title }}</text>
          <text v-if="item.summary" style="font-size: 24rpx; color: #999; margin-top: 8rpx; display: -webkit-box; -webkit-line-clamp: 2; line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;">{{ item.summary }}</text>
        </view>
        <image v-if="props.showImage && item.coverImage" :src="item.coverImage" mode="aspectFill" style="width: 120rpx; height: 120rpx; border-radius: 12rpx; flex-shrink: 0" />
      </view>
      <view v-if="props.showStats" style="display: flex; gap: 24rpx; margin-top: 16rpx">
        <text style="font-size: 22rpx; color: #999">👍 {{ item.upNum || 0 }}</text>
        <text style="font-size: 22rpx; color: #999">💬 {{ item.commentNum || 0 }}</text>
        <text style="font-size: 22rpx; color: #999">👁 {{ item.viewNum || 0 }}</text>
      </view>
    </view>
    <view v-if="postList.length === 0" style="text-align: center; padding: 48rpx; color: #ccc">
      <text style="font-size: 28rpx">暂无帖子</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getPostItemStyle, goContentDetail } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any>; postList: any[] }>()
</script>
