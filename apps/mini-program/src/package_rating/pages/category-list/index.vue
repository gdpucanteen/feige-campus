<template>
  <view class="rating-category-page">
    <CustomNavBar :title="t('评分分类')" show-back />
    <scroll-view scroll-y class="rating-category-page__scroll" @scrolltolower="loadMore">
      <!-- BUG-10修复: 后端 RatingCategory 字段为 id/categoryName/categoryIcon/sortOrder，
           原先读 categoryId/color/emoji/description 导致 key 恒 undefined、跳转分类过滤失效 -->
      <view v-for="cat in list" :key="cat.id" class="rating-category-page__card t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goObjectList(cat.id, cat.categoryName)">
        <view class="rating-category-page__icon">
          <text style="font-size: 40rpx; color: #fff">{{ cat.categoryIcon || '📊' }}</text>
        </view>
        <view class="rating-category-page__info">
          <text class="rating-category-page__name">{{ cat.categoryName }}</text>
        </view>
        <text class="rating-category-page__arrow">›</text>
      </view>
      <view v-if="list.length === 0 && !loading" class="rating-category-page__empty">
        <view class="medal"><view class="fi fi--xl fi-clipboard" /></view>
        <text class="rating-category-page__empty-text">{{ t('暂无评分分类') }}</text>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

/** 对齐后端 RatingCategory 实体字段 */
interface RatingCategory {
  id: number | string
  categoryName: string
  categoryIcon?: string
  sortOrder?: number
}

const { t } = useI18n()
const auth = useAuthStore()
const list = ref<RatingCategory[]>([])
const loading = ref(true)

useLoad(() => loadData())
const loadData = async () => {
  loading.value = true
  try {
    const res = await ratingApi.categoryList(auth.schoolId)
    list.value = (res || []) as RatingCategory[]
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const loadMore = () => { /* 数据一次性加载，无需分页 */ }
const goObjectList = (categoryId: number | string, name: string) => {
  Taro.navigateTo({ url: `/package_rating/pages/object-list/index?categoryId=${categoryId}&title=${encodeURIComponent(name)}` })
}
</script>

<style lang="scss">
.rating-category-page {
  min-height: 100vh; background: var(--bg-primary);
  &__scroll { height: calc(100vh - 140rpx); }
  &__card { display: flex; align-items: center; background: var(--bg-card); margin: 12rpx 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__icon { width: 80rpx; height: 80rpx; border-radius: 16rpx; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
  &__info { flex: 1; margin-left: 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__desc { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__arrow { font-size: var(--fs-36); color: var(--text-disabled); }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
}
</style>
