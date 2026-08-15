<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; align-items: center; gap: 24rpx">
      <image v-if="p.avatar" :src="p.avatar" style="width: 96rpx; height: 96rpx; border-radius: 50%" />
      <view style="flex: 1">
        <text style="font-size: 30rpx; font-weight: 600; color: #333">{{ p.nickname || '用户' }}</text>
        <text v-if="p.desc" style="font-size: 24rpx; color: #999; display: block; margin-top: 4rpx">{{ p.desc }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface UserCardBlockData {
  avatar?: string
  nickname?: string
  desc?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: UserCardBlockData
}

const props = defineProps<{ block: BlockData; props: UserCardBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
