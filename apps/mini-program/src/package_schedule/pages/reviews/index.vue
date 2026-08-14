<template>
  <view class="reviews-page">
    <CustomNavBar :title="t('课程评价')" show-back />

    <!-- 搜索栏 -->
    <view class="reviews-page__search">
      <input v-model="searchText" class="reviews-page__search-input" :placeholder="t('搜索课程名称或老师名')" @confirm="onSearch" />
      <view class="reviews-page__search-btn" @tap="onSearch">{{ t('搜索') }}</view>
    </view>

    <!-- 搜索范围 -->
    <view class="reviews-page__filter">
      <view v-for="(item, i) in searchItems" :key="i" class="reviews-page__filter-item" :class="{ active: currentSearchItem === i }" @tap="onSearchTypeChange(i)">
        {{ item.name }}
      </view>
    </view>

    <!-- 课程列表 -->
    <scroll-view scroll-y class="reviews-page__list" @scrolltolower="loadMore">
      <view v-if="loading && courseList.length === 0" class="reviews-page__loading">{{ t('加载中...') }}</view>
      <view v-if="!loading && courseList.length === 0" class="reviews-page__empty">{{ t('暂无课程数据') }}</view>

      <view v-for="course in courseList" :key="course.id" class="reviews-page__card" @tap="goDetail(course)">
        <view class="reviews-page__card-info">
          <text class="reviews-page__card-name">《{{ course.name }}》</text>
          <text class="reviews-page__card-teacher">{{ t('任课老师') }}：{{ course.teacher }}</text>
          <text v-if="course.commentNum > 0" class="reviews-page__card-count">{{ course.commentNum }}{{ t('条评价') }}</text>
          <text v-else class="reviews-page__card-count-empty">{{ t('暂无评价') }}</text>
        </view>
        <view class="reviews-page__card-btn">{{ t('查看/写评价') }}</view>
      </view>

      <view v-if="loading && courseList.length > 0" class="reviews-page__more">{{ t('加载更多...') }}</view>
      <view v-if="!loading && !hasMore && courseList.length > 0" class="reviews-page__end">{{ t('没有更多了') }}</view>
    </scroll-view>

    <!-- 添加评价 FAB -->
    <view class="reviews-page__fab" @tap="goAdd">
      <text>✏️</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(false)
const hasMore = ref(true)
const page = ref(1)
const searchText = ref('')
const currentSearchItem = ref(0)
const courseList = ref<CourseRatingItem[]>([])

interface CourseRatingItem {
  id?: string | number
  objectId?: string | number
  name: string
  teacher?: string
  avgScore?: number
  count?: number
  commentNum: number
}

const searchItems = [
  { name: t('课程名称'), value: 'course' },
  { name: t('老师名'), value: 'teacher' },
]

useLoad(() => { loadData() })

const loadData = async (isLoadMore = false) => {
  if (loading.value) return
  if (!isLoadMore) { page.value = 1; loading.value = true }
  try {
    const res = await ratingApi.objectList({
      schoolId: auth.schoolId,
      keyword: searchText.value || undefined,
      searchType: searchItems[currentSearchItem.value]?.value,
    }) as CourseRatingItem[] | { list?: CourseRatingItem[] }
    const items: CourseRatingItem[] = Array.isArray(res) ? res : (res?.list || [])
    if (isLoadMore) {
      courseList.value = [...courseList.value, ...items]
    } else {
      courseList.value = items
    }
    hasMore.value = items.length >= 20
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const onSearch = () => { loadData() }
const onSearchTypeChange = (i: number) => { currentSearchItem.value = i; loadData() }
const loadMore = () => { if (hasMore.value && !loading.value) { page.value++; loadData(true) } }

const goDetail = (course: CourseRatingItem) => {
  Taro.navigateTo({ url: `/package_schedule/pages/review-detail/index?id=${course.objectId || course.id}&name=${encodeURIComponent(course.name)}&teacher=${encodeURIComponent(course.teacher || '')}` })
}

const goAdd = () => {
  Taro.navigateTo({ url: '/package_schedule/pages/review-add/index' })
}
</script>

<style lang="scss">
.reviews-page { min-height: 100vh; background: #f5f5f5; }
.reviews-page__search { display: flex; align-items: center; padding: 16rpx 24rpx; background: #fff; gap: 16rpx; }
.reviews-page__search-input { flex: 1; height: 72rpx; background: #f5f5f5; border-radius: 36rpx; padding: 0 32rpx; font-size: 28rpx; }
.reviews-page__search-btn { color: #4f46e5; font-size: 28rpx; font-weight: 600; }
.reviews-page__filter { display: flex; gap: 16rpx; padding: 16rpx 24rpx; background: #fff; }
.reviews-page__filter-item { padding: 12rpx 24rpx; background: #f5f5f5; border-radius: 24rpx; font-size: 24rpx; color: #666; }
.reviews-page__filter-item.active { background: #4f46e5; color: #fff; }
.reviews-page__list { height: calc(100vh - 300rpx); }
.reviews-page__loading, .reviews-page__empty { text-align: center; padding: 80rpx; color: #999; font-size: 28rpx; }
.reviews-page__more, .reviews-page__end { text-align: center; padding: 24rpx; color: #ccc; font-size: 24rpx; }
.reviews-page__card { display: flex; align-items: center; justify-content: space-between; background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 0 16rpx 12rpx; }
.reviews-page__card-info { flex: 1; }
.reviews-page__card-name { font-size: 30rpx; font-weight: 700; color: #333; display: block; }
.reviews-page__card-teacher { font-size: 26rpx; color: #4f46e5; display: block; margin-top: 8rpx; }
.reviews-page__card-count { font-size: 24rpx; color: #ff4d4f; display: block; margin-top: 8rpx; }
.reviews-page__card-count-empty { font-size: 24rpx; color: #999; display: block; margin-top: 8rpx; }
.reviews-page__card-btn { background: #ff4d4f; color: #fff; padding: 12rpx 20rpx; border-radius: 12rpx; font-size: 22rpx; white-space: nowrap; }
.reviews-page__fab { position: fixed; right: 32rpx; bottom: 120rpx; width: 96rpx; height: 96rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; font-size: 40rpx; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); }
</style>
