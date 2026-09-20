<template>
  <view class="rating-object-page">
    <CustomNavBar :title="title || t('评分对象')" show-back />
    <!-- 搜索 -->
    <view class="rating-object-page__search">
      <input class="rating-object-page__search-input" :placeholder="t('搜索评分对象...')" :value="keyword"
        @input="(e: any) => keyword = e.detail.value" @confirm="search" />
    </view>
    <!-- 列表 -->
    <scroll-view scroll-y class="rating-object-page__scroll" @scrolltolower="loadMore">
      <!-- BUG-11修复: 字段对齐 RatingObject 实体（id/objectImage/averageScore/ratingCount），
           原先 objectId/avgScore/scoreCount/avatar 恒 undefined，点击进详情必然失败 -->
      <view v-for="obj in list" :key="obj.id" class="rating-object-page__card t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(obj.id)">
        <view class="rating-object-page__avatar">
          <image v-if="obj.objectImage" :src="obj.objectImage" mode="aspectFill" class="rating-object-page__avatar-img" />
          <text v-else class="fs-40">{{ obj.objectName?.[0] || '?' }}</text>
        </view>
        <view class="rating-object-page__info">
          <text class="rating-object-page__name">{{ obj.objectName }}</text>
          <view class="rating-object-page__meta">
            <text class="rating-object-page__score">⭐ {{ obj.averageScore != null ? Number(obj.averageScore).toFixed(1) : t('暂无') }}</text>
            <text class="rating-object-page__count">{{ obj.ratingCount || 0 }} {{ t('人评分') }}</text>
          </view>
        </view>
        <text class="rating-object-page__arrow">›</text>
      </view>
      <view v-if="list.length === 0 && !loading" class="rating-object-page__empty">
        <view class="medal medal--accent"><view class="fi fi--xl fi-search" /></view>
        <text class="rating-object-page__empty-text">{{ t('暂无评分对象') }}</text>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

/** 对齐后端 RatingObject 实体字段 */
interface RatingObjectItem {
  id: number
  objectName: string
  objectImage?: string
  averageScore?: number
  ratingCount?: number
}

function normalizeObjectList(response: unknown): RatingObjectItem[] {
  if (Array.isArray(response)) return response as RatingObjectItem[]
  if (response && typeof response === 'object' && Array.isArray((response as { list?: unknown[] }).list)) {
    return (response as { list: RatingObjectItem[] }).list
  }
  return []
}

const { t } = useI18n()
const auth = useAuthStore()
const router = useRouter()
const title = ref('')
const categoryId = ref('')
const keyword = ref('')
const list = ref<RatingObjectItem[]>([])
const loading = ref(true)

useLoad(() => {
  title.value = router.params.title ? (() => { try { return decodeURIComponent(router.params.title) } catch { return router.params.title } })() : t('评分对象')
  categoryId.value = router.params.categoryId || ''
  loadData()
})

const loadData = async () => {
  loading.value = true
  try {
    const res = await ratingApi.objectList({
      schoolId: auth.schoolId,
      categoryId: Number(categoryId.value) || undefined,
      keyword: keyword.value || undefined,
    })
    list.value = normalizeObjectList(res)
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const search = () => loadData()
const loadMore = () => { /* 数据一次性加载，无需分页 */ }
const goDetail = (objectId: number | string) => {
  Taro.navigateTo({ url: `/package_rating/pages/object-detail/index?objectId=${objectId}` })
}
</script>

<style lang="scss">
.rating-object-page {
  min-height: 100vh; background: var(--bg-primary);
  &__search { padding: 16rpx 24rpx; background: var(--bg-card); }
  &__search-input { width: 100%; height: 64rpx; background: var(--bg-primary); border-radius: 32rpx; padding: 0 24rpx; font-size: var(--fs-26); }
  &__scroll { height: calc(100vh - 220rpx); }
  &__card { display: flex; align-items: center; background: var(--bg-card); margin: 12rpx 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__avatar { width: 80rpx; height: 80rpx; border-radius: 50%; background: var(--bg-primary); display: flex; align-items: center; justify-content: center; flex-shrink: 0; overflow: hidden; }
  &__avatar-img { width: 100%; height: 100%; }
  &__info { flex: 1; margin-left: 20rpx; }
  &__name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__meta { display: flex; gap: 16rpx; margin-top: 8rpx; }
  &__score { font-size: var(--fs-26); color: var(--warning); font-weight: 600; }
  &__count { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__arrow { font-size: var(--fs-36); color: var(--text-disabled); }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
}
</style>
