<template>
  <view :style="getWrapperStyle(p)">
    <view style="border: 2rpx dashed #4f46e5; borderRadius: 16rpx; padding: 24rpx; text-align: center">
      <view class="medal medal--xs medal--star"><view class="fi fi--md fi-ticket" /></view>
      <text style="font-size: 30rpx; font-weight: 600; color: #4f46e5; display: block; margin-top: 8rpx">{{ p.title || '优惠券' }}</text>
      <text v-if="p.desc" style="font-size: 24rpx; color: #999; display: block; margin-top: 4rpx">{{ p.desc }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface CouponBlockData {
  title?: string
  desc?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: CouponBlockData
}

const props = defineProps<{ block: BlockData; props: CouponBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
