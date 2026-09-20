<template>
  <view :style="getWrapperStyle(p)">
    <view class="secondhand-list" :style="{ gridTemplateColumns: `repeat(${toPositiveInt(p.columns, 2, 6)}, 1fr)` }">
      <view
        v-for="item in list"
        :key="item.id || item.secondHandId"
        class="secondhand-item t-press"
        hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id || item.secondHandId)">
        <image v-if="item.image || item.coverUrl" class="secondhand-item__img" :src="ossImage(item.image || item.coverUrl, 300)" mode="aspectFill" />
        <view v-else class="secondhand-item__placeholder">
          <view class="fi fi--md fi-box" />
        </view>
        <view class="secondhand-item__info">
          <text class="secondhand-item__title">{{ item.title || item.productName || '商品' }}</text>
          <view class="secondhand-item__bottom">
            <text v-if="p.showPrice" class="secondhand-item__price">¥{{ item.price || 0 }}</text>
            <text v-if="p.showSeller" class="secondhand-item__seller">{{ item.sellerName || item.userName || '匿名' }}</text>
          </view>
        </view>
      </view>
    </view>
    <view v-if="!list.length" class="secondhand-empty">
      <text>暂无二手商品</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { secondhandApi } from '@/services/api'
import { getWrapperStyle, toPositiveInt } from './composables'

interface SecondhandItem {
  id?: string
  secondHandId?: string
  title?: string
  productName?: string
  image?: string
  coverUrl?: string
  price?: number
  sellerName?: string
  userName?: string
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<SecondhandItem[]>([])

const goDetail = (id?: string) => {
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
  }
}

onMounted(async () => {
  try {
    const res = await secondhandApi.list({ page: 1, size: toPositiveInt(p.value.pageSize, 10, 100) })
    list.value = ((res as { list?: SecondhandItem[] })?.list) || []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.secondhand-list { display: grid; gap: 16rpx; }
.secondhand-item { background: var(--bg-card); border-radius: 16rpx; overflow: hidden; }
.secondhand-item__img { width: 100%; height: 240rpx; }
.secondhand-item__placeholder { width: 100%; height: 240rpx; background: var(--bg-primary); display: flex; align-items: center; justify-content: center; font-size: var(--fs-60); }
.secondhand-item__info { padding: 16rpx; }
.secondhand-item__title { font-size: var(--fs-26); color: var(--text-primary); display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.secondhand-item__bottom { display: flex; justify-content: space-between; align-items: center; margin-top: 8rpx; }
.secondhand-item__price { font-size: var(--fs-32); font-weight: 700; color: var(--danger); }
.secondhand-item__seller { font-size: var(--fs-22); color: var(--text-tertiary); }
.secondhand-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
