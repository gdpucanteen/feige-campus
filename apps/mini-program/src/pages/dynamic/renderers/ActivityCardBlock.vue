<template>
  <view :style="{ background: props.props.bgColor || '#fff', borderRadius: (toNumber(props.props.borderRadius, 12)) * 2 + 'rpx', overflow: 'hidden', boxShadow: '0 4rpx 24rpx rgba(0,0,0,0.08)' }" hover-class="h-dim" :hover-stay-time="90" @tap="handleAction(props.props)">
    <view :style="{ height: '280rpx', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
      <image v-if="props.props.image" :src="props.props.image" mode="aspectFill" style="width:100%;height:100%" />
      <view class="medal medal--sm medal--accent"><view class="fi fi--lg fi-target" /></view>
    </view>
    <view style="padding: 24rpx 32rpx">
      <text style="font-size: 32rpx; font-weight: 600">{{ props.props.title }}</text>
      <text style="font-size: 26rpx; color: #999; margin-top: 8rpx; display: block">{{ props.props.desc }}</text>
      <view style="display: flex; gap: 24rpx; margin-top: 16rpx">
        <text v-if="props.props.startTime" style="font-size: 24rpx; color: #999">🕐 {{ props.props.startTime }}</text>
        <text v-if="props.props.location" style="font-size: 24rpx; color: #999">📍 {{ props.props.location }}</text>
      </view>
      <text style="font-size: 24rpx; color: #4f46e5; margin-top: 16rpx; display: block">已报名 {{ toNumber(props.props.joinCount, 0) }} 人</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { handleAction, toNumber } from './composables'
interface ActivityCardProps {
  bgColor?: string
  borderRadius?: number
  image?: string
  title?: string
  desc?: string
  startTime?: string
  location?: string
  joinCount?: number
}

const props = defineProps<{
  block: unknown
  props: ActivityCardProps
}>()
</script>
