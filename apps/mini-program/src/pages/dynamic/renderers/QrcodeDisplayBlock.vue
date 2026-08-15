<template>
  <view :style="getWrapperStyle(p)">
    <view style="text-align: center; padding: 24rpx">
      <view style="display: inline-block; padding: 16rpx 32rpx; background: #f5f5f5; border-radius: 8rpx">
        <text style="font-size: 24rpx; color: #666">{{ p.text || '二维码区域' }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface QrcodeDisplayBlockData {
  text?: string
  src?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: QrcodeDisplayBlockData
}

const props = defineProps<{ block: BlockData; props: QrcodeDisplayBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
