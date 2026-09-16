<template>
  <view class="index-page">
    <CustomNavBar :title="t('肥哥校园')" transparent />
    <!-- 搜索入口 -->
    <view class="index-page__search" @tap="goSearch">
      <text class="index-page__search-icon">🔍</text>
      <text class="index-page__search-placeholder">{{ t('搜索帖子、话题...') }}</text>
    </view>

    <!-- AG1: 快捷入口 -->
    <view class="index-page__quick-entry">
      <view class="index-page__quick-item" @tap="goQuickEntry('publish')">
        <text class="index-page__quick-icon">📝</text>
        <text class="index-page__quick-label">{{ t('发帖') }}</text>
      </view>
      <view class="index-page__quick-item" @tap="goQuickEntry('vote')">
        <text class="index-page__quick-icon">📊</text>
        <text class="index-page__quick-label">{{ t('投票') }}</text>
      </view>
      <view class="index-page__quick-item" @tap="goQuickEntry('errand')">
        <text class="index-page__quick-icon">🏃</text>
        <text class="index-page__quick-label">{{ t('跑腿') }}</text>
      </view>
      <!-- P0-5: 二手闲置全站入口（原藏在"我的"二级菜单） -->
      <view class="index-page__quick-item" @tap="goSecondhand">
        <text class="index-page__quick-icon">🛍️</text>
        <text class="index-page__quick-label">{{ t('闲置') }}</text>
      </view>
      <view class="index-page__quick-item" @tap="goQuickEntry('checkin')">
        <text class="index-page__quick-icon">📅</text>
        <text class="index-page__quick-label">{{ t('签到') }}</text>
      </view>
    </view>

    <!-- P1-6: 置顶帖区域（仅在“最新”/“热门”tab 且无话题筛选时显示） -->
    <view v-if="topContents.length > 0 && !selectedTopic && sort !== 'follow'" class="index-page__top-section">
      <view class="index-page__top-header">
        <text class="index-page__top-title">📌 {{ t('置顶') }}</text>
      </view>
      <scroll-view scroll-x class="index-page__top-scroll" show-scrollbar="false">
        <view class="index-page__top-list">
          <view v-for="item in topContents" :key="item.contentId" class="index-page__top-item" @tap="goDetail(item.contentId)">
            <view class="index-page__top-item-content">
              <text class="index-page__top-item-title">{{ item.title }}</text>
              <text class="index-page__top-item-meta">{{ item.nickName }} · 👍{{ item.upNum }}</text>
            </view>
            <text v-if="item.isSpecial" class="index-page__top-item-special">⭐</text>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 排序选项 -->
    <view class="index-page__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['index-page__tab', { 'index-page__tab--active': sort === tab.value }]"
        @tap="handleSort(tab.value)">{{ tab.label }}</text>
    </view>

    <!-- 热门话题横栏 -->
    <scroll-view v-if="hotTopics.length > 0" scroll-x class="index-page__topics" show-scrollbar="false">
      <view class="index-page__topics-inner">
        <text
          :class="['index-page__topic-chip', { 'index-page__topic-chip--active': selectedTopic === '' }]"
          @tap="handleSelectTopic('')"
        >{{ t('全部') }}</text>
        <text
          v-for="topic in hotTopics"
          :key="topic"
          :class="['index-page__topic-chip', { 'index-page__topic-chip--active': selectedTopic === topic }]"
          @tap="handleSelectTopic(topic)"
        >#{{ topic }}</text>
      </view>
    </scroll-view>

    <!-- AB1: 话题广场入口 -->
    <view v-if="hotTopics.length > 0" class="index-page__topic-square" @tap="goTopicSquare">
      <text class="index-page__topic-square-icon">🏷️</text>
      <text class="index-page__topic-square-text">{{ t('话题广场') }}</text>
      <text class="index-page__topic-square-arrow">›</text>
    </view>

    <!-- P2-1: 跨校广场入口 — 同校流之外的跨校社交距离 -->
    <view class="index-page__topic-square" @tap="goCrossSquare">
      <text class="index-page__topic-square-icon">🌐</text>
      <text class="index-page__topic-square-text">{{ t('跨校广场') }}</text>
      <text class="index-page__topic-square-arrow">›</text>
    </view>

    <!-- 自定义下拉刷新动画 -->
    <view v-if="refreshing" class="index-page__refreshing">
      <view class="index-page__refreshing-icon">⟳</view>
      <text class="index-page__refreshing-text">{{ t('正在刷新...') }}</text>
    </view>

    <!-- 骨架屏 -->
    <view v-if="loading" class="index-page__skeleton">
      <Skeleton :loading="true" type="post-list" :count="4" />
    </view>

    <!-- 错误态（首屏加载失败，提供重试） -->
    <ErrorState v-else-if="loadError" :text="t('内容加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />

    <!-- 帖子瀑布流（CSS columns 自动分栏，避免 JS 分栏高度不均衡） -->
    <scroll-view v-else-if="contents.length > 0" scroll-y class="index-page__scroll" :lower-threshold="300" @scrolltolower="handleLoadMore">
      <view class="index-page__waterfall">
        <PostCard v-for="item in contents" :key="item.contentId" :content="item"
          @like="(id: string) => handleLike(id)" @collect="(id: string) => handleCollect(id)" />
      </view>
      <view v-if="hasMore" class="index-page__loading"><text>{{ t('加载中...') }}</text></view>
      <view v-else class="index-page__end"><text>{{ t('没有更多了~') }}</text></view>
      <!-- IntersectionObserver 哨兵元素 -->
      <view id="load-more-sentinel" class="index-page__sentinel" />
    </scroll-view>

    <!-- 空状态 -->
    <EmptyState v-else type="post" :text="t('还没有帖子，快来发第一帖吧！')" :action-text="t('去发帖')" @action="goPublish" />

    <!-- 浮动发帖按钮 -->
    <view class="index-page__fab" @tap="goPublish">
      <text style="font-size: 48rpx">✏️</text>
    </view>

    <!-- 首次使用引导 -->
    <OnboardingOverlay @finish="onOnboardingFinish" />
  </view>
</template>

<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import Taro, { usePullDownRefresh, useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import PostCard from '@/components/PostCard.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
import OnboardingOverlay from '@/components/OnboardingOverlay.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useRecommend } from '@/composables/useRecommend'
import { useAnalytics } from '@/composables/useAnalytics'
import { useNetworkStatus } from '@/composables/useNetworkStatus'
import './index.scss'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const { trackInterest, recommendSort } = useRecommend()
const { trackPageView, trackInteraction, startPageTimer, endPageTimer } = useAnalytics()
const { isOnline, showOfflineToast } = useNetworkStatus()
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
  /** BUG-7修复: 后端 Content 实体字段为 liked/collected（无 isLiked/isCollected） */
  liked?: boolean
  collected?: boolean
  isSpecial?: number
}

const auth = useAuthStore()

const contents = ref<HomeContentItem[]>([])
const loading = ref(true)
// P1-15: 首屏加载失败态（内联 ErrorState + 重试，替代纯 toast）
const loadError = ref(false)
const refreshing = ref(false)
const page = ref(1)
const hasMore = ref(true)
const sort = ref<'recommend' | 'follow' | 'latest' | 'hottest'>('recommend')
const hotTopics = ref<string[]>([])
const selectedTopic = ref('')
// P1-6: 置顶帖
const topContents = ref<HomeContentItem[]>([])
// 修复: 请求 ID 追踪，防止快速切换排序/话题时旧请求覆盖新数据
let loadRequestId = 0

const tabs = [
  { label: t('推荐'), value: 'recommend' as const },
  { label: t('关注'), value: 'follow' as const },
  { label: t('最新'), value: 'latest' as const },
  { label: t('热门'), value: 'hottest' as const },
]

const loadData = async (pageNum = 1, sortType = sort.value) => {
  if (pageNum === 1) { loading.value = true; loadError.value = false }
  // 修复: 竞态条件防护
  const currentRequestId = ++loadRequestId
  try {
    // 话题筛选优先
    if (selectedTopic.value) {
      const res = await contentApi.searchByTopic(selectedTopic.value, pageNum, 10)
      if (currentRequestId !== loadRequestId) return // 已有新请求，放弃当前结果
      const list = (res?.list || []) as unknown as HomeContentItem[]
      // 推荐排序: 「最新」模式下使用推荐算法排序
      const sorted = sortType === 'latest' ? recommendSort(list) : list
      contents.value = pageNum === 1 ? sorted : [...contents.value, ...sorted]
      hasMore.value = res?.hasMore
    } else {
      const res = await contentApi.getHome({ page: pageNum, pageSize: 10, schoolId: auth.schoolId, requestType: sortType === 'hottest' ? 'hot' : sortType === 'follow' ? 'follow' : sortType === 'recommend' ? 'recommend' : '', userId: sortType === 'follow' ? auth.user?.id : undefined })
      if (currentRequestId !== loadRequestId) return // 已有新请求，放弃当前结果
      const list = (res?.list || []) as unknown as HomeContentItem[]
      const sorted = sortType === 'latest' ? recommendSort(list) : list
      contents.value = pageNum === 1 ? sorted : [...contents.value, ...sorted]
      hasMore.value = res.hasMore
    }
    page.value = pageNum
  } catch {
    if (currentRequestId === loadRequestId) {
      // P1-15: 首屏失败 → 内联错误态；加载更多失败 → toast
      if (pageNum === 1) loadError.value = true
      else Taro.showToast({ title: t('加载失败'), icon: 'none' })
    }
  } finally {
    if (currentRequestId === loadRequestId) loading.value = false
    Taro.stopPullDownRefresh()
  }
}

// P1-15: 错误态重试
const handleRetry = () => { loadData(1, sort.value) }

usePullDownRefresh(() => {
  Taro.vibrateShort({ type: 'light' })
  refreshing.value = true
  loadData(1, sort.value).finally(() => { refreshing.value = false })
})

// IntersectionObserver 无限滚动优化
let scrollObserver: Taro.IntersectionObserver | null = null
let observerTimer: ReturnType<typeof setTimeout> | null = null
const setupObserver = () => {
  if (scrollObserver) scrollObserver.disconnect()
  scrollObserver = Taro.createIntersectionObserver({ thresholds: [0], observeAll: false })
  scrollObserver.relativeToViewport({ bottom: 300 }).observe('#load-more-sentinel', (res) => {
    if ((res.intersectionRatio ?? 0) > 0 && !loading.value && hasMore.value) {
      handleLoadMore()
    }
  })
}

useLoad(async () => {
  startPageTimer('index')
  trackPageView('index')
  // 加载热门话题
  try { hotTopics.value = await contentApi.getHotTopics(10) } catch { /* ignore */ }
  // P1-6: 加载置顶帖（仅在非关注流时加载）
  try {
    topContents.value = (await contentApi.getTopContents()) as unknown as HomeContentItem[] || []
  } catch { /* ignore */ }
  await loadData(1, 'recommend')
  // 延迟设置观察者，确保 DOM 已渲染
  observerTimer = setTimeout(setupObserver, 500)
  endPageTimer('index')
  // 网络状态检查
  if (!isOnline.value) showOfflineToast()
})

onUnmounted(() => {
  if (observerTimer) { clearTimeout(observerTimer); observerTimer = null }
  if (scrollObserver) { scrollObserver.disconnect(); scrollObserver = null }
})

// M16修复: 添加防抖锁，防止快速多次触发 loadMore
let loadMoreLock = false
const handleLoadMore = () => {
if (loadMoreLock || loading.value || !hasMore.value) return
loadMoreLock = true
// P1修复: 锁在请求完成后释放（而非固定300ms），防止慢网重复加载同一页
loadData(page.value + 1, sort.value).finally(() => {
  loadMoreLock = false
})
}
const handleSort = (s: 'recommend' | 'follow' | 'latest' | 'hottest') => { sort.value = s; trackInteraction('sort_change', { sort: s }); loadData(1, s) }
const handleSelectTopic = (topic: string) => {
  selectedTopic.value = topic
  loadData(1)
}
const handleLike = (id: string) => {
  const item = contents.value.find(c => c.contentId === id)
  if (item) {
    trackInterest('like', { plateName: item.plateName, nickName: item.nickName })
  }
}
const handleCollect = (id: string) => {
  const item = contents.value.find(c => c.contentId === id)
  if (item) {
    trackInterest('collect', { plateName: item.plateName, nickName: item.nickName })
  }
}
const goPublish = () => Taro.navigateTo({ url: '/pages/publish/index' })
const goSearch = () => Taro.navigateTo({ url: '/pages/search/index' })
// P1-6: 跳转帖子详情
// BUG-1修复: content-detail 页读取的是 `id` 参数（options?.id），参数名必须为 id
const goDetail = (contentId: string) => Taro.navigateTo({ url: `/pages/content-detail/index?id=${contentId}` })

// AG1: 快捷入口
const goQuickEntry = (type: string) => {
  const routes: Record<string, string> = {
    publish: '/pages/publish/index',
    vote: '/pages/vote/index',
    // P0修复: 跑腿入口改为正确的分包路径
    errand: '/package_errand/pages/errand-list/index',
    // P0修复: 签到入口改为正确的分包路径
    checkin: '/package_misc/pages/clock-in/index',
  }
  const route = routes[type]
  if (route) {
    // P0修复: navigateTo 添加 fail 回调，给用户反馈
    Taro.navigateTo({
      url: route,
      fail: (err) => {
        console.error('导航失败:', type, err)
        Taro.showToast({ title: '页面打开失败', icon: 'none' })
      },
    })
  } else {
    Taro.showToast({ title: '功能开发中', icon: 'none' })
  }
}

// AB1: 话题广场
const goTopicSquare = () => {
  Taro.navigateTo({ url: '/pages/search/index?tab=topic' })
}
// P2-1: 跨校广场
const goCrossSquare = () => {
  Taro.navigateTo({ url: '/package_cross/pages/square/index' })
}
// P0-5: 二手闲置首页入口
const goSecondhand = () => {
  Taro.navigateTo({ url: '/package_trade/pages/secondhand/index' })
}
const onOnboardingFinish = () => { Taro.showToast({ title: t('欢迎来到肥哥校园！'), icon: 'none', duration: 1500 }) }
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.index-page {
  min-height: 100vh; background: var(--bg-primary);
  /* P1-6: 置顶帖区域 */
  &__top-section { background: var(--bg-card); margin-top: 12rpx; padding: 16rpx 0; }
  &__top-header { padding: 0 24rpx 12rpx; }
  &__top-title { font-size: 28rpx; font-weight: 600; color: var(--text-primary); }
  &__top-scroll { white-space: nowrap; }
  &__top-list { display: inline-flex; gap: 12rpx; padding: 0 24rpx; }
  &__top-item { display: inline-flex; align-items: center; gap: 12rpx; min-width: 400rpx; padding: 16rpx 24rpx; background: var(--bg-hover); border-radius: var(--radius-lg); }
  &__top-item-content { flex: 1; }
  &__top-item-title { display: block; font-size: 26rpx; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 300rpx; }
  &__top-item-meta { display: block; font-size: 22rpx; color: var(--text-tertiary); margin-top: 4rpx; }
  &__top-item-special { font-size: 28rpx; }
  &__tabs { display: flex; padding: 16rpx 24rpx; gap: 32rpx; background: var(--bg-card); }
  &__search { display: flex; align-items: center; gap: 8rpx; margin: 16rpx 24rpx 0; height: 64rpx; background: var(--bg-card); border-radius: var(--radius-full); padding: 0 24rpx; }
  &__search-icon { font-size: 28rpx; }
  &__search-placeholder { font-size: 26rpx; color: var(--text-disabled); }
  /* AG1: 快捷入口 */
  &__quick-entry { display: flex; justify-content: space-around; padding: 20rpx 24rpx; background: var(--bg-card); margin-top: 12rpx; }
  &__quick-item { display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
  &__quick-icon { font-size: 44rpx; }
  &__quick-label { font-size: 22rpx; color: var(--text-secondary); }
  &__tab { font-size: 28rpx; color: var(--text-tertiary); padding: 8rpx 0; position: relative; }
  &__tab--active { color: var(--accent); font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 40rpx; height: 4rpx; background: var(--accent); border-radius: 2rpx; } }
  &__topics { white-space: nowrap; background: var(--bg-card); padding: 12rpx 0; border-bottom: 1rpx solid var(--border-light); }
  &__topics-inner { display: inline-flex; gap: 12rpx; padding: 0 24rpx; }
  &__topic-square { display: flex; align-items: center; padding: 16rpx 24rpx; background: var(--bg-card); border-bottom: 1rpx solid var(--border-light); }
  &__topic-square-icon { font-size: 32rpx; margin-right: 12rpx; }
  &__topic-square-text { flex: 1; font-size: 26rpx; color: var(--accent); font-weight: 500; }
  &__topic-square-arrow { font-size: 32rpx; color: var(--text-disabled); }
  &__topic-chip { display: inline-block; padding: 8rpx 24rpx; font-size: 24rpx; color: var(--text-secondary); background: var(--bg-hover); border-radius: 20rpx; white-space: nowrap; }
  &__topic-chip--active { color: var(--accent-contrast); background: var(--accent); font-weight: 600; }
  &__scroll { height: calc(100vh - 180rpx); }
  &__skeleton { padding: 16rpx; }
  &__waterfall { column-count: 2; column-gap: 16rpx; padding: 16rpx; }
  /* PostCard 在瀑布流中避免被分栏截断 */
  &__waterfall > :deep(.post-card) { break-inside: avoid; margin-bottom: 16rpx; display: inline-block; width: 100%; }
  &__loading, &__end { text-align: center; padding: 24rpx; font-size: 24rpx; color: var(--text-disabled); }
  &__sentinel { height: 1rpx; }
  &__refreshing { display: flex; align-items: center; justify-content: center; gap: 12rpx; padding: 16rpx; background: var(--bg-card); }
  &__refreshing-icon { font-size: 32rpx; color: var(--accent); animation: index-refresh-spin 0.6s linear infinite; display: inline-block; }
  &__refreshing-text { font-size: 24rpx; color: var(--text-tertiary); }
  &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: var(--text-tertiary); margin-top: 16rpx; }
  &__fab { position: fixed; right: 32rpx; bottom: 120rpx; width: 100rpx; height: 100rpx; background: var(--accent); border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); z-index: 100; }
}

@keyframes index-refresh-spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
</style>
