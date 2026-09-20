<template>
  <view class="reviews-page">
    <CustomNavBar :title="t('课程评价')" show-back />

    <!-- 搜索栏 -->
    <view class="reviews-page__search">
      <input v-model="searchText" class="reviews-page__search-input" :placeholder="t('搜索课程名称或老师名')" @confirm="onSearch" />
      <view class="reviews-page__search-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="onSearch">{{ t('搜索') }}</view>
    </view>

    <!-- 搜索范围 -->
    <view class="reviews-page__filter">
      <view v-for="(item, i) in searchItems" :key="i" class="reviews-page__filter-item t-press" :class="{ active: currentSearchItem === i }" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="onSearchTypeChange(i)">
        {{ item.name }}
      </view>
    </view>

    <!-- V3-R2-2: 评分制式历史说明（列表均分按 10 分制展示，部分老评分为 5 分制） -->
    <view class="reviews-page__scale-hint">{{ SCALE_HINT }}</view>

    <!-- 课程列表 -->
    <scroll-view scroll-y class="reviews-page__list" @scrolltolower="loadMore">
      <view v-if="loading && courseList.length === 0" class="reviews-page__loading">{{ t('加载中...') }}</view>
      <view v-if="!loading && courseList.length === 0" class="reviews-page__empty">{{ t('暂无课程数据') }}</view>

      <view v-for="course in courseList" :key="course.id" class="reviews-page__card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(course)">
        <view class="reviews-page__card-info">
          <text class="reviews-page__card-name">《{{ course.objectName }}》</text>
          <text v-if="course.description" class="reviews-page__card-teacher">{{ course.description }}</text>
          <text v-if="(course.ratingCount || 0) > 0" class="reviews-page__card-count">{{ course.ratingCount }}{{ t('条评价') }}{{ course.averageScore != null ? ' · ' + Number(course.averageScore).toFixed(1) + t('分') : '' }}</text>
          <text v-else class="reviews-page__card-count-empty">{{ t('暂无评价') }}</text>
        </view>
        <view class="reviews-page__card-btn">{{ t('查看/写评价') }}</view>
      </view>

      <view v-if="loading && courseList.length > 0" class="reviews-page__more">{{ t('加载更多...') }}</view>
      <view v-if="!loading && !hasMore && courseList.length > 0" class="reviews-page__end">{{ t('没有更多了') }}</view>
    </scroll-view>

    <!-- 添加评价 FAB -->
    <view class="reviews-page__fab t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goAdd">
      <view class="u-inline-row"><view class="fi fi--xs fi-pen" /></view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi, request } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

/** V3-R2-2: 评分制式历史说明（与 object-detail/review-detail 同口径；i18n 缺失 key 时回退中文原文） */
const SCALE_HINT = t('2026-09 前的部分历史评分为 5 分制，其余为 10 分制')
const loading = ref(false)
const hasMore = ref(true)
const page = ref(1)
const searchText = ref('')
const currentSearchItem = ref(0)
const courseList = ref<CourseRatingItem[]>([])

/** 对齐后端 RatingObject 实体字段 */
interface CourseRatingItem {
  id: string | number
  objectName: string
  description?: string
  objectImage?: string
  averageScore?: number
  ratingCount?: number
}

interface ObjectListResult {
  list: CourseRatingItem[]
  total: number
}

const searchItems = [
  { name: t('课程名称'), value: 'course' },
  { name: t('老师名'), value: 'teacher' },
]

useLoad(() => { loadData() })

const PAGE_SIZE = 20

const loadData = async (isLoadMore = false) => {
  if (loading.value) return
  if (!isLoadMore) { page.value = 1; loading.value = true }
  try {
    const keyword = searchText.value || undefined
    // BUG-7修复: 后端 /v1/rating/object/list 仅按 objectName 模糊匹配，
    // "按老师名"搜索改用 /v1/rating/search（searchByCourseOrTeacher，含 description 匹配）
    if (keyword && searchItems[currentSearchItem.value]?.value === 'teacher') {
      const list = await request<CourseRatingItem[]>({
        url: '/v1/rating/search',
        params: { keyword, schoolId: auth.schoolId },
      })
      const items = Array.isArray(list) ? list : []
      courseList.value = isLoadMore ? [...courseList.value, ...items] : items
      hasMore.value = false // 该端点为一次性返回前100条，无分页
    } else {
      // BUG-7修复: 传 page/pageSize 走服务端分页（原实现每次追加同一份全量列表）
      const res = await ratingApi.objectList({
        schoolId: auth.schoolId,
        keyword,
        page: page.value,
        pageSize: PAGE_SIZE,
      }) as unknown as ObjectListResult
      const items: CourseRatingItem[] = res?.list || []
      courseList.value = isLoadMore ? [...courseList.value, ...items] : items
      hasMore.value = courseList.value.length < (res?.total ?? 0)
    }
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
  Taro.navigateTo({ url: `/package_schedule/pages/review-detail/index?id=${course.id}&name=${encodeURIComponent(course.objectName)}` })
}

const goAdd = () => {
  Taro.navigateTo({ url: '/package_schedule/pages/review-add/index' })
}
</script>

<style lang="scss">
.reviews-page { min-height: 100vh; background: var(--bg-primary); }
.reviews-page__search { display: flex; align-items: center; padding: 16rpx 24rpx; background: var(--bg-card); gap: 16rpx; }
.reviews-page__search-input { flex: 1; height: 72rpx; background: var(--bg-primary); border-radius: 36rpx; padding: 0 32rpx; font-size: var(--fs-28); }
.reviews-page__search-btn { color: var(--accent); font-size: var(--fs-28); font-weight: 600; }
.reviews-page__filter { display: flex; gap: 16rpx; padding: 16rpx 24rpx; background: var(--bg-card); }
.reviews-page__filter-item { padding: 12rpx 24rpx; background: var(--bg-primary); border-radius: 24rpx; font-size: var(--fs-24); color: var(--text-secondary); }
.reviews-page__filter-item.active { background: var(--accent); color: #fff; }
/* V3-R2-2: 历史评分制式说明 */
.reviews-page__scale-hint { padding: 8rpx 24rpx; font-size: var(--fs-20); color: var(--text-tertiary); }
.reviews-page__list { height: calc(100vh - 300rpx); }
.reviews-page__loading, .reviews-page__empty { text-align: center; padding: 80rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
.reviews-page__more, .reviews-page__end { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }
.reviews-page__card { display: flex; align-items: center; justify-content: space-between; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 0 16rpx 12rpx; }
.reviews-page__card-info { flex: 1; }
.reviews-page__card-name { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); display: block; }
.reviews-page__card-teacher { font-size: var(--fs-26); color: var(--accent); display: block; margin-top: 8rpx; }
.reviews-page__card-count { font-size: var(--fs-24); color: var(--danger); display: block; margin-top: 8rpx; }
.reviews-page__card-count-empty { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 8rpx; }
.reviews-page__card-btn { background: var(--danger); color: #fff; padding: 12rpx 20rpx; border-radius: 12rpx; font-size: var(--fs-22); white-space: nowrap; }
.reviews-page__fab { position: fixed; right: 32rpx; bottom: 120rpx; width: 96rpx; height: 96rpx; background: var(--accent); border-radius: 50%; display: flex; align-items: center; justify-content: center; font-size: var(--fs-40); box-shadow: var(--shadow-fab); }
</style>
