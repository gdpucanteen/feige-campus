<template>
  <view :style="getWrapperStyle(p)">
    <view
      v-for="item in list"
      :key="item.id"
      class="errand-item t-press"
      hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
      <view class="errand-item__header">
        <text class="errand-item__title">{{ item.title || item.description || '跑腿订单' }}</text>
        <text v-if="p.showCost" class="errand-item__cost">¥{{ item.cost || item.reward || 0 }}</text>
      </view>
      <view v-if="p.showPublisher" class="errand-item__meta">
        <text class="errand-item__publisher">{{ item.publisherName || item.userName || '匿名' }}</text>
        <text class="errand-item__time">{{ item.createTime || '' }}</text>
      </view>
    </view>
    <view v-if="!list.length" class="errand-empty">
      <text>暂无跑腿订单</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { errandApi } from '@/services/api'
import { getWrapperStyle, toPositiveInt } from './composables'

interface ErrandItem {
  id: string
  title?: string
  description?: string
  cost?: number
  reward?: number
  publisherName?: string
  userName?: string
  createTime?: string
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<ErrandItem[]>([])

const goDetail = (id: string) => {
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/package_errand/pages/errand-detail/index?id=${id}` })
  }
}

onMounted(async () => {
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      page: 1,
      pageSize: toPositiveInt(p.value.pageSize, 10, 100),
    }
    if (p.value.orderKind) params.orderKind = p.value.orderKind as string
    const res = await errandApi.list(params)
    list.value = ((res as { list?: ErrandItem[] })?.list) || []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.errand-item { background: var(--bg-card); padding: 24rpx; border-bottom: 1rpx solid var(--separator); }
.errand-item__header { display: flex; justify-content: space-between; align-items: center; }
.errand-item__title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.errand-item__cost { font-size: var(--fs-28); color: var(--danger); font-weight: 600; margin-left: 16rpx; }
.errand-item__meta { display: flex; justify-content: space-between; margin-top: 8rpx; }
.errand-item__publisher { font-size: var(--fs-24); color: var(--text-tertiary); }
.errand-item__time { font-size: var(--fs-24); color: var(--text-disabled); }
.errand-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
