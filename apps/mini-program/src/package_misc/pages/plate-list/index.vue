<template>
  <view class="plate-list-page">
    <CustomNavBar :title="t('板块广场')" show-back />
    <!-- 搜索框 -->
    <view class="plate-list-page__search">
      <input
        v-model="keyword"
        class="plate-list-page__search-input"
        :placeholder="t('搜索板块名称')"
        confirm-type="search"
        @confirm="handleSearch"
      />
      <text class="plate-list-page__search-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleSearch">{{ t('搜索') }}</text>
    </view>

    <!-- 分类切换 -->
    <scroll-view scroll-x class="plate-list-page__cate" enhanced :show-scrollbar="false">
      <view
        v-for="cate in categories"
        :key="cate.cateId"
        :class="['plate-list-page__cate-item', { 'plate-list-page__cate-item--active': currentCate === cate.cateId }]"
        class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchCate(cate.cateId)">
        <text>{{ cate.cateName }}</text>
      </view>
    </scroll-view>

    <!-- 板块列表 -->
    <view v-if="loading && plateList.length === 0" class="plate-list-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!loading && filteredPlateList.length === 0" class="plate-list-page__empty">
      <view class="medal"><view class="fi fi--xl fi-inbox" /></view>
      <text class="plate-list-page__empty-text">{{ t('暂无板块') }}</text>
    </view>

    <scroll-view v-else scroll-y class="plate-list-page__list" @scrolltolower="loadMore">
      <view
        v-for="item in filteredPlateList"
        :key="item.plateId"
        class="plate-list-page__card t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goPlateDetail(item.plateId)">
        <image
          class="plate-list-page__card-img"
          :src="item.portraitUrl || defaultIcon"
          mode="aspectFill"
        />
        <view class="plate-list-page__card-info">
          <text class="plate-list-page__card-name">{{ item.name }}</text>
          <text class="plate-list-page__card-desc">{{ item.introduction || t('暂无介绍') }}</text>
          <view class="plate-list-page__card-meta">
            <text>{{ item.upNum || 0 }}人已加入</text>
            <text>{{ item.contentNum || 0 }}篇内容</text>
          </view>
        </view>
      </view>
      <view v-if="!hasMore" class="plate-list-page__end"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const keyword = ref('')
type Plate = {
  plateId?: string | number
  portraitUrl?: string
  name?: string
  introduction?: string
  upNum?: number
  contentNum?: number
}
const plateList = ref<Plate[]>([])
const currentCate = ref(0)
const page = ref(1)
const hasMore = ref(true)

const defaultIcon = 'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect width="100" height="100" rx="20" fill="%234f46e5"/><text x="50" y="65" font-size="40" text-anchor="middle" fill="white">BBS</text></svg>'

const categories = [
  { cateId: 0, cateName: t('全部') },
  { cateId: 1, cateName: t('推荐') },
  { cateId: 2, cateName: t('热门') },
  { cateId: 3, cateName: t('自建') },
  { cateId: 4, cateName: t('自由区') },
]

useLoad(() => {
  loadData()
})

const loadData = async (isLoadMore = false) => {
  if (!isLoadMore) {
    page.value = 1
    loading.value = true
    hasMore.value = true
  }
  try {
    const schoolId = auth.schoolId || 1
    const res = await contentApi.getPlates(schoolId, currentCate.value) as Plate[]
    // BUG-32修复: getPlates 一次性返回全量板块（无分页参数），
    // 原先 hasMore = res.length >= 10 并在触底时重复 concat 全量列表 → 列表成倍重复。
    // 首次加载后置 hasMore=false，不再追加。
    plateList.value = isLoadMore ? [...plateList.value, ...(res || [])] : (res || [])
    hasMore.value = false
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const switchCate = (cateId: number) => {
  if (currentCate.value === cateId) return
  currentCate.value = cateId
  loadData()
}

// 计算属性: 按关键字过滤板块列表
const filteredPlateList = computed(() => {
  if (!keyword.value.trim()) return plateList.value
  const kw = keyword.value.trim().toLowerCase()
  return plateList.value.filter(
    (item) =>
      (item.name && item.name.toLowerCase().includes(kw)) ||
      (item.introduction && item.introduction.toLowerCase().includes(kw))
  )
})

const handleSearch = () => {
  // computed 属性自动处理过滤，这里只需确保数据已加载
  if (plateList.value.length === 0) {
    loadData()
  }
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadData(true)
  }
}

const goPlateDetail = (plateId: string | number | undefined) => {
  // P0-3: 跳转板块详情页（修复原跳 content-detail 的断链）
  Taro.navigateTo({ url: `/package_misc/pages/plate-detail/index?plateId=${plateId}` })
}
</script>

<style lang="scss">
.plate-list-page {
  min-height: 100vh; background: var(--bg-primary);
  &__search { display: flex; align-items: center; padding: 16rpx 24rpx; background: var(--bg-card); gap: 16rpx; }
  &__search-input { flex: 1; height: 64rpx; background: var(--bg-primary); border-radius: 32rpx; padding: 0 24rpx; font-size: var(--fs-28); }
  &__search-btn { color: var(--accent); font-size: var(--fs-28); padding: 8rpx 16rpx; }
  &__cate { display: flex; white-space: nowrap; background: var(--bg-card); padding: 0 16rpx 16rpx; border-bottom: 1rpx solid var(--border-light); }
  &__cate-item { display: inline-block; padding: 12rpx 24rpx; margin-right: 8rpx; border-radius: 24rpx; font-size: var(--fs-26); color: var(--text-secondary); background: var(--bg-primary); }
  &__cate-item--active { color: #fff; background: var(--accent); font-weight: 600; }
  &__list { height: calc(100vh - 280rpx); padding: 16rpx; }
  &__card { display: flex; align-items: center; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
  &__card-img { width: 100rpx; height: 100rpx; border-radius: 16rpx; flex-shrink: 0; background: var(--border-light); }
  &__card-info { flex: 1; margin-left: 24rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__card-name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__card-desc { font-size: var(--fs-24); color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 1; }
  &__card-meta { display: flex; gap: 24rpx; font-size: var(--fs-22); color: var(--text-tertiary); }
  &__loading, &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__end { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
}
</style>
