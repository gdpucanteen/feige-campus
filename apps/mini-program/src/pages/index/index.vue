<template>
  <view class="index-page">
    <CustomNavBar :title="t('肥哥校园')" transparent />

    <!-- 排序选项 -->
    <view class="index-page__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['index-page__tab', { 'index-page__tab--active': sort === tab.value }]"
        @tap="handleSort(tab.value)">{{ tab.label }}</text>
    </view>

    <!-- 帖子瀑布流 -->
    <scroll-view v-if="contents.length > 0" scroll-y class="index-page__scroll" @scrolltolower="handleLoadMore">
      <view class="index-page__waterfall">
        <view class="index-page__column">
          <PostCard v-for="item in leftColumn" :key="item.contentId" :content="item"
            @like="(id: string) => handleLike(id)" @collect="(id: string) => handleCollect(id)" />
        </view>
        <view class="index-page__column">
          <PostCard v-for="item in rightColumn" :key="item.contentId" :content="item"
            @like="(id: string) => handleLike(id)" @collect="(id: string) => handleCollect(id)" />
        </view>
      </view>
      <view v-if="hasMore" class="index-page__loading"><text>加载中...</text></view>
      <view v-else class="index-page__end"><text>没有更多了~</text></view>
    </scroll-view>

    <!-- 空状态 / 加载中 -->
    <view v-else-if="loading" class="index-page__empty">
      <text style="font-size: 80rpx">⏳</text>
      <text class="index-page__empty-text">加载中...</text>
    </view>
    <view v-else class="index-page__empty">
      <text style="font-size: 80rpx">📭</text>
      <text class="index-page__empty-text">{{ t('还没有帖子，快来发第一帖吧！') }}</text>
    </view>

    <!-- 浮动发帖按钮 -->
    <view class="index-page__fab" @tap="goPublish">
      <text style="font-size: 48rpx">✏️</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { usePullDownRefresh, useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import PostCard from '@/components/PostCard.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import './index.scss'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// 首页帖子列表数据结构（匹配后端实际返回字段）
interface HomeContentItem {
  contentId: string
  userId?: string
  title: string
  contentText: string
  contentUrl?: string | string[]
  coverUrl?: string
  headimgUrl?: string
  nickName?: string
  plateName?: string
  upNum: number
  commentNum: number
  forwardNum?: number
  isLiked: boolean
  isCollected?: boolean
}

const auth = useAuthStore()

const contents = ref<HomeContentItem[]>([])
const loading = ref(true)
const page = ref(1)
const hasMore = ref(true)
const sort = ref<'latest' | 'hottest'>('latest')

const tabs = [
  { label: t('最新'), value: 'latest' as const },
  { label: t('热门'), value: 'hottest' as const },
]

const leftColumn = computed(() => contents.value.filter((_, i) => i % 2 === 0))
const rightColumn = computed(() => contents.value.filter((_, i) => i % 2 === 1))

const loadData = async (pageNum = 1, sortType = sort.value) => {
  if (pageNum === 1) loading.value = true
  try {
    const res = await contentApi.getHome({ page: pageNum, pageSize: 10, schoolId: auth.schoolId, requestType: sortType === 'hottest' ? 'hot' : '' })
    const list = res.list as unknown as HomeContentItem[]
    contents.value = pageNum === 1 ? list : [...contents.value, ...list]
    hasMore.value = res.hasMore
    page.value = pageNum
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    Taro.stopPullDownRefresh()
  }
}

usePullDownRefresh(() => { Taro.vibrateShort({ type: 'light' }); loadData(1, sort.value) })
useLoad(() => loadData(1, 'latest'))

// M16修复: 添加防抖锁，防止快速多次触发 loadMore
let loadMoreLock = false
const handleLoadMore = () => {
  if (loadMoreLock || loading.value || !hasMore.value) return
  loadMoreLock = true
  loadData(page.value + 1, sort.value).finally(() => {
    // 延迟释放锁，防止快速连续触发
    setTimeout(() => { loadMoreLock = false }, 300)
  })
}
const handleSort = (s: 'latest' | 'hottest') => { sort.value = s; loadData(1, s) }
const handleLike = (id: string) => {
  // PostCard内部已调用API并更新了自身props，这里同步更新列表数据
  const item = contents.value.find(c => c.contentId === id)
  if (item) {
    // PostCard已直接修改了item的isLiked和upNum，Vue3响应式会自动触发更新
    // 这里不需要额外操作，但保留回调以便未来扩展
  }
}
const handleCollect = (_id: string) => {
  // B6修复: PostCard内部已调用API并更新了自身状态，这里保留回调以便未来扩展（如收藏列表同步）
}
const goPublish = () => Taro.navigateTo({ url: '/pages/publish/index' })
</script>

<style lang="scss">
.index-page {
  min-height: 100vh; background: #f5f5f5;
  &__tabs { display: flex; padding: 16rpx 24rpx; gap: 32rpx; background: #fff; }
  &__tab { font-size: 28rpx; color: #999; padding: 8rpx 0; position: relative; }
  &__tab--active { color: #4f46e5; font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 40rpx; height: 4rpx; background: #4f46e5; border-radius: 2rpx; } }
  &__scroll { height: calc(100vh - 180rpx); }
  &__waterfall { display: flex; gap: 16rpx; padding: 16rpx; }
  &__column { flex: 1; display: flex; flex-direction: column; gap: 16rpx; }
  &__loading, &__end { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
  &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__fab { position: fixed; right: 32rpx; bottom: 120rpx; width: 100rpx; height: 100rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); z-index: 100; }
}
</style>
