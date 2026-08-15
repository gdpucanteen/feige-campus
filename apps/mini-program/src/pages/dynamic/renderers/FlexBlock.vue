<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; flex-wrap: wrap; gap: 16rpx">
      <slot />
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface FlexBlockData {
  bgColor?: string
  borderRadius?: number
  direction?: string
  gap?: number
}

interface BlockData {
  type?: string
  props?: FlexBlockData
}

const props = defineProps<{ block: BlockData; props: FlexBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
