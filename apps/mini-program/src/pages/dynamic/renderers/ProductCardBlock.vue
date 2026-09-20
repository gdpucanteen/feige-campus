<template>
  <view :style="getWrapperStyle(p)">
    <!-- P0修复: 支持多商品列表（admin 写入 products[]），回退到单商品模式 -->
    <view v-if="productList.length > 0" style="display: flex; flex-wrap: wrap; gap: 16rpx">
      <view v-for="(product, i) in productList" :key="i" :style="{ width: columnWidth, borderRadius: (toNumber(p.borderRadius, 12)) * 2 + 'rpx', overflow: 'hidden', background: '#fff' }" hover-class="h-dim" :hover-stay-time="90" @tap="navigateTo(product.url || '')">
        <image v-if="product.image" :src="ossImage(product.image, 300)" mode="aspectFill" style="width: 100%; height: 280rpx" />
        <view style="padding: 16rpx">
          <text style="font-size: 26rpx; font-weight: 600; color: #333; display: block">{{ product.title }}</text>
          <view v-if="p.showPrice !== false && product.price !== undefined" style="display: flex; align-items: baseline; margin-top: 8rpx">
            <text style="font-size: 32rpx; color: #ff4d4f; font-weight: bold">¥{{ product.price }}</text>
          </view>
          <text v-if="p.showTag !== false && product.tag" style="font-size: 20rpx; color: #ff4d4f; border: 1rpx solid #ff4d4f; border-radius: 4rpx; padding: 2rpx 8rpx; display: inline-block; margin-top: 8rpx">{{ product.tag }}</text>
        </view>
      </view>
    </view>
    <!-- 回退: 单商品模式（兼容旧数据） -->
    <view v-else-if="p.title || p.image">
      <image v-if="p.image" :src="ossImage(p.image, 300)" mode="aspectFill" style="width: 100%; height: 280rpx; border-radius: 16rpx" />
      <view style="padding: 24rpx">
        <text style="font-size: 30rpx; font-weight: 600; color: #333">{{ p.title }}</text>
        <text v-if="p.price !== undefined" style="font-size: 36rpx; color: #ff4d4f; font-weight: bold; display: block; margin-top: 8rpx">¥{{ p.price }}</text>
        <text v-if="p.desc" style="font-size: 24rpx; color: #999; display: block; margin-top: 8rpx">{{ p.desc }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { getWrapperStyle, parseList, navigateTo, toNumber, toPositiveInt } from './composables'
import { computed } from 'vue'

interface ProductItem {
  title?: string
  price?: string | number
  image?: string
  tag?: string
  url?: string
}

interface ProductCardBlockData {
  // P0修复: 兼容 admin 写入的 `products[]` 多商品和旧单商品模式
  products?: ProductItem[] | string
  columns?: number
  showPrice?: boolean
  showTag?: boolean
  // 旧单商品字段
  title?: string
  desc?: string
  price?: number
  image?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: ProductCardBlockData
}

const props = defineProps<{ block: BlockData; props: ProductCardBlockData }>()
const p = computed(() => props.props || props.block?.props || {})

// P0修复: 读取多商品列表
const productList = computed(() => {
  if (p.value.products) return parseList<ProductItem>(p.value.products)
  return []
})

const columnWidth = computed(() => {
  const cols = toPositiveInt(p.value.columns, 2, 4)
  return `calc(${Math.floor(100 / cols)}% - 16rpx)`
})
</script>
