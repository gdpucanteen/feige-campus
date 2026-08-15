<template>
  <view :style="getWrapperStyle(p)">
    <view v-for="(step, i) in parseList<StepItem>(p.steps)" :key="i" style="display: flex; gap: 24rpx; margin-bottom: 24rpx">
      <view style="width: 64rpx; height: 64rpx; border-radius: 50%; background: #4f46e5; display: flex; align-items: center; justify-content: center; flex-shrink: 0">
        <text style="color: #fff; font-size: 28rpx; font-weight: bold">{{ i + 1 }}</text>
      </view>
      <view style="flex: 1; padding-top: 8rpx">
        <text style="font-size: 28rpx; font-weight: 600; color: #333">{{ step.title }}</text>
        <text v-if="step.desc" style="font-size: 24rpx; color: #999; display: block; margin-top: 4rpx">{{ step.desc }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, parseList } from './composables'
import { computed } from 'vue'

interface StepItem {
  title: string
  desc?: string
}

interface StepGuideBlockData {
  steps?: StepItem[] | string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: StepGuideBlockData
}

const props = defineProps<{ block: BlockData; props: StepGuideBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
