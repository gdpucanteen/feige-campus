<template>
  <view :style="getWrapperStyle(p)">
    <view class="exchange-grid" :style="{ gridTemplateColumns: `repeat(${toPositiveInt(p.columns, 2, 4)}, 1fr)` }">
      <view
        v-for="item in list"
        :key="item.id || item.itemId"
        class="exchange-grid__item t-press"
        hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goExchange">
        <image v-if="item.image || item.coverUrl" class="exchange-grid__img" :src="item.image || item.coverUrl" mode="aspectFill" />
        <view v-else class="exchange-grid__placeholder">
          <view class="fi fi--md fi-gift" />
        </view>
        <text class="exchange-grid__name">{{ item.name || item.itemName || '商品' }}</text>
        <view v-if="p.showPrice" class="exchange-grid__price">
          <text class="exchange-grid__price-num">{{ item.scorePrice || item.price || 0 }}</text>
          <text class="exchange-grid__price-unit">积分</text>
        </view>
        <text v-if="p.showStock && (item.stock !== undefined)" class="exchange-grid__stock">库存{{ item.stock }}件</text>
      </view>
    </view>
    <view v-if="!list.length" class="exchange-empty">
      <text>暂无兑换商品</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { exchangeApi } from '@/services/api'
import { getWrapperStyle, toPositiveInt } from './composables'

interface ExchangeItem {
  id?: number
  itemId?: string
  name?: string
  itemName?: string
  image?: string
  coverUrl?: string
  scorePrice?: number
  price?: number
  stock?: number
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<ExchangeItem[]>([])

const goExchange = () => {
  Taro.navigateTo({ url: '/package_misc/pages/exchange-center/index' })
}

onMounted(async () => {
  try {
    const res = await exchangeApi.items(1, toPositiveInt(p.value.pageSize, 8, 100))
    list.value = ((res as unknown as { list?: ExchangeItem[] })?.list) || []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.exchange-grid { display: grid; gap: 16rpx; }
.exchange-grid__item { background: var(--bg-card); border-radius: 16rpx; overflow: hidden; padding: 16rpx; text-align: center; }
.exchange-grid__img { width: 100%; height: 200rpx; border-radius: 12rpx; }
.exchange-grid__placeholder { width: 100%; height: 200rpx; background: var(--bg-primary); border-radius: 12rpx; display: flex; align-items: center; justify-content: center; font-size: var(--fs-60); }
.exchange-grid__name { font-size: var(--fs-26); color: var(--text-primary); display: block; margin-top: 12rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.exchange-grid__price { display: flex; align-items: baseline; justify-content: center; gap: 4rpx; margin-top: 8rpx; }
.exchange-grid__price-num { font-size: var(--fs-32); font-weight: 700; color: var(--danger); }
.exchange-grid__price-unit { font-size: var(--fs-22); color: var(--danger); }
.exchange-grid__stock { font-size: var(--fs-22); color: var(--text-tertiary); display: block; margin-top: 4rpx; }
.exchange-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
