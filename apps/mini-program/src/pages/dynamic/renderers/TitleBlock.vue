<template>
  <view :style="getWrapperStyle(p)">
    <!-- P0修复: 兼容 admin 写入的 content/subTitle 和旧 title/subtitle -->
    <view :style="titleStyle">{{ titleText }}</view>
    <view v-if="subtitleText" :style="subtitleStyle">{{ subtitleText }}</view>
    <view v-if="p.desc" style="font-size: 26rpx; color: #666; margin-top: 12rpx">{{ p.desc }}</view>
    <view v-if="p.showDivider" :style="dividerStyle" />
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle, type StyleObj } from './composables'
import { computed } from 'vue'

interface TitleBlockData {
  // P0修复: 兼容 admin 的 content/subTitle 和旧 title/subtitle
  content?: string
  subTitle?: string
  title?: string
  subtitle?: string
  desc?: string
  fontSize?: number
  color?: string
  fontWeight?: string
  textAlign?: string
  subColor?: string
  showDivider?: boolean
  dividerColor?: string
  bgColor?: string
  borderRadius?: number
  marginTop?: number
  marginBottom?: number
}

interface BlockData {
  type?: string
  props?: TitleBlockData
}

const props = defineProps<{ block: BlockData; props: TitleBlockData }>()
const p = computed(() => props.props || props.block?.props || {})

// P0修复: 优先读 admin 写入的 content，回退到旧 title
const titleText = computed(() => p.value.content || p.value.title || '')
const subtitleText = computed(() => p.value.subTitle || p.value.subtitle || '')

// 类型安全的 style 计算属性
const titleStyle = computed<StyleObj>(() => ({
  fontSize: (p.value.fontSize || 20) * 2 + 'rpx',
  fontWeight: p.value.fontWeight || 'bold',
  color: p.value.color || '#1a1a1a',
  textAlign: p.value.textAlign || 'left',
}))
const subtitleStyle = computed<StyleObj>(() => ({
  fontSize: '24rpx',
  color: p.value.subColor || '#999',
  marginTop: '8rpx',
  textAlign: p.value.textAlign || 'left',
}))
const dividerStyle = computed<StyleObj>(() => ({
  height: '1rpx',
  background: p.value.dividerColor || '#e8e8e8',
  marginTop: '12rpx',
}))
</script>
