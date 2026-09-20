<template>
  <view :style="getFloatStyle(p)" hover-class="h-dim" :hover-stay-time="90" @tap="handleAction(p)">
    <text style="font-size: 40rpx; color: #fff">{{ p.icon || '✚' }}</text>
  </view>
</template>

<script setup lang="ts">
import { getFloatStyle, handleAction } from './composables'
import { computed } from 'vue'

interface FloatButtonBlockData {
  icon?: string
  position?: string
  size?: number
  bgColor?: string
  offsetBottom?: number
  offsetSide?: number
  actionType?: string
  actionUrl?: string
}

interface BlockData {
  type?: string
  props?: FloatButtonBlockData
}

const props = defineProps<{ block: BlockData; props: FloatButtonBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
