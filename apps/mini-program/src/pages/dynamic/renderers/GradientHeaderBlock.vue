<template>
  <view :style="{ background: `linear-gradient(135deg, ${p.gradientFrom || '#667eea'}, ${p.gradientTo || '#764ba2'})`, padding: '48rpx 32rpx', borderRadius: (toNumber(p.borderRadius, 16)) * 2 + 'rpx' }">
    <text style="font-size: 40rpx; font-weight: bold; color: #fff">{{ p.title || '标题' }}</text>
    <text v-if="p.subtitle" style="font-size: 26rpx; color: rgba(255,255,255,0.8); display: block; margin-top: 8rpx">{{ p.subtitle }}</text>
  </view>
</template>

<script setup lang="ts">
import { toNumber } from './composables'
import { computed } from 'vue'

interface GradientHeaderBlockData {
  title?: string
  subtitle?: string
  gradientFrom?: string
  gradientTo?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: GradientHeaderBlockData
}

const props = defineProps<{ block: BlockData; props: GradientHeaderBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
