<template>
  <view :style="getWrapperStyle(p)">
    <view
      v-for="item in list"
      :key="item.id || item.objectId"
      class="rating-card t-press"
      hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id || item.objectId)">
      <view class="rating-card__main">
        <text class="rating-card__name">{{ item.name || item.objectName || '评分对象' }}</text>
        <text v-if="p.showCount" class="rating-card__count">{{ item.commentCount || item.rateCount || 0 }}人评价</text>
      </view>
      <view v-if="p.showScore" class="rating-card__score">
        <text class="rating-card__score-num">{{ item.avgScore || item.averageScore || '0.0' }}</text>
        <text class="rating-card__score-unit">分</text>
      </view>
    </view>
    <view v-if="!list.length" class="rating-empty">
      <text>暂无评分数据</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { ratingApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { getWrapperStyle, toPositiveInt } from './composables'

interface RatingItem {
  id?: string
  objectId?: string
  name?: string
  objectName?: string
  avgScore?: number
  averageScore?: number
  commentCount?: number
  rateCount?: number
}

function normalizeRatingItems(response: unknown): RatingItem[] {
  if (Array.isArray(response)) return response as RatingItem[]
  if (response && typeof response === 'object' && Array.isArray((response as { list?: unknown[] }).list)) {
    return (response as { list: RatingItem[] }).list
  }
  return []
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<RatingItem[]>([])
const auth = useAuthStore()

const goDetail = (id?: string) => {
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/package_rating/pages/object-detail/index?objectId=${id}` })
  }
}

onMounted(async () => {
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      schoolId: auth.schoolId,
    }
    if (p.value.categoryId) params.categoryId = Number(p.value.categoryId)
    const res = await ratingApi.objectList(params as { schoolId: number; categoryId?: number; keyword?: string })
    list.value = normalizeRatingItems(res)
    const pageSize = toPositiveInt(p.value.pageSize, 10, 100)
    if (list.value.length > pageSize) {
      list.value = list.value.slice(0, pageSize)
    }
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.rating-card { display: flex; justify-content: space-between; align-items: center; background: var(--bg-card); padding: 24rpx; border-bottom: 1rpx solid var(--separator); }
.rating-card__main { flex: 1; }
.rating-card__name { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
.rating-card__count { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 8rpx; }
.rating-card__score { display: flex; align-items: baseline; gap: 4rpx; }
.rating-card__score-num { font-size: var(--fs-36); font-weight: 700; color: var(--warning); }
.rating-card__score-unit { font-size: var(--fs-22); color: var(--warning); }
.rating-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
