<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; align-items: center; gap: 24rpx">
      <view style="width: 96rpx; height: 96rpx; border-radius: 50%; background: #4f46e5; display: flex; align-items: center; justify-content: center">
        <text style="font-size: 36rpx; color: #fff">{{ p.icon || '👤' }}</text>
      </view>
      <view style="flex: 1">
        <text style="font-size: 30rpx; font-weight: 600; color: #333">{{ p.name || '联系人' }}</text>
        <text v-if="p.phone" style="font-size: 24rpx; color: #999; display: block; margin-top: 4rpx" hover-class="h-dim" :hover-stay-time="90" @tap="handleCall(p.phone)">{{ p.phone }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, handleCall } from './composables'
import { computed } from 'vue'

interface ContactCardBlockData {
  name?: string
  phone?: string
  icon?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: ContactCardBlockData
}

const props = defineProps<{ block: BlockData; props: ContactCardBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
