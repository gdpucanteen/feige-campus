<template>
  <view class="rating-category-page">
    <CustomNavBar :title="t('评分分类')" show-back />
    <scroll-view scroll-y class="rating-category-page__scroll" @scrolltolower="loadMore">
      <view v-for="cat in list" :key="cat.categoryId" class="rating-category-page__card"
        @tap="goObjectList(cat.categoryId, cat.categoryName)">
        <view class="rating-category-page__icon" :style="{ background: cat.color || '#4f46e5' }">
          <text style="font-size: 40rpx; color: #fff">{{ cat.emoji || '📊' }}</text>
        </view>
        <view class="rating-category-page__info">
          <text class="rating-category-page__name">{{ cat.categoryName }}</text>
          <text class="rating-category-page__desc">{{ cat.description || t('点击查看详情') }}</text>
        </view>
        <text class="rating-category-page__arrow">›</text>
      </view>
      <view v-if="list.length === 0 && !loading" class="rating-category-page__empty">
        <text style="font-size: 80rpx">📋</text>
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

interface RatingCategory {
  categoryId: string
  categoryName: string
  color?: string
  emoji?: string
  description?: string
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
const goObjectList = (categoryId: string, name: string) => {
  Taro.navigateTo({ url: `/package_rating/pages/object-list/index?categoryId=${categoryId}&title=${encodeURIComponent(name)}` })
}
</script>

<style lang="scss">
.rating-category-page {
  min-height: 100vh; background: #f5f5f5;
  &__scroll { height: calc(100vh - 140rpx); }
  &__card { display: flex; align-items: center; background: #fff; margin: 12rpx 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__icon { width: 80rpx; height: 80rpx; border-radius: 16rpx; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
  &__info { flex: 1; margin-left: 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__name { font-size: 30rpx; font-weight: 600; color: #333; }
  &__desc { font-size: 24rpx; color: #999; }
  &__arrow { font-size: 36rpx; color: #ccc; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
}
</style>
