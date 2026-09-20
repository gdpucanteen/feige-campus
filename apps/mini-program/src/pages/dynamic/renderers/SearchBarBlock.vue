<template>
  <view :style="getWrapperStyle(p)">
    <view style="display: flex; align-items: center; background: #f5f5f5; borderRadius: 40rpx; padding: 16rpx 24rpx">
      <view class="fi fi--md fi-search" style="font-size: 28rpx; color: #999; margin-right: 8rpx" />
      <input
        v-model="keyword"
        type="text"
        :placeholder="p.placeholder || '搜索'"
        style="flex: 1; font-size: 26rpx; border: none; background: transparent"
        confirm-type="search"
        @confirm="submitSearch"
      />
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { getWrapperStyle, handleAction } from './composables'
import { computed, ref } from 'vue'

interface SearchBarBlockData {
  placeholder?: string
  bgColor?: string
  borderRadius?: number
  actionType?: string
  actionUrl?: string
}

interface BlockData {
  type?: string
  props?: SearchBarBlockData
}

const props = defineProps<{ block: BlockData; props: SearchBarBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
const keyword = ref('')

const submitSearch = () => {
  const configuredUrl = p.value.actionUrl?.trim()
  if (configuredUrl) {
    handleAction({ ...p.value, actionUrl: configuredUrl.replaceAll('{keyword}', encodeURIComponent(keyword.value)) })
    return
  }
  Taro.navigateTo({ url: `/pages/search/index?keyword=${encodeURIComponent(keyword.value)}` })
}
</script>
