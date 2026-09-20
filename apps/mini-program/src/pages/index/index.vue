<template>
  <view class="index-page">
    <CustomNavBar :title="t('肥哥校园')" :transparent="!scrolled" />

    <view class="index-page__head">
      <!-- 搜索入口 -->
      <view class="index-page__search t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="80" @tap="goSearch">
        <view class="fi fi--sm fi-search index-page__search-icon" />
        <text class="index-page__search-placeholder">{{ t('搜索帖子、话题...') }}</text>
      </view>

      <!-- AG1: 快捷入口 -->
      <view class="index-page__quick-entry">
        <view class="index-page__quick-item t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="80" @tap="goQuickEntry('publish')">
          <view class="index-page__quick-tile index-page__quick-tile--pen"><view class="fi fi--md fi-pen" /></view>
          <text class="index-page__quick-label">{{ t('发帖') }}</text>
        </view>
        <view class="index-page__quick-item t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="80" @tap="goQuickEntry('vote')">
          <view class="index-page__quick-tile index-page__quick-tile--info"><view class="fi fi--md fi-chart" /></view>
          <text class="index-page__quick-label">{{ t('投票') }}</text>
        </view>
        <view class="index-page__quick-item t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="80" @tap="goQuickEntry('errand')">
          <view class="index-page__quick-tile index-page__quick-tile--warn"><view class="fi fi--md fi-bolt" /></view>
          <text class="index-page__quick-label">{{ t('跑腿') }}</text>
        </view>
        <!-- P0-5: 二手闲置全站入口（原藏在"我的"二级菜单） -->
        <view class="index-page__quick-item t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="80" @tap="goSecondhand">
          <view class="index-page__quick-tile index-page__quick-tile--price"><view class="fi fi--md fi-tag" /></view>
          <text class="index-page__quick-label">{{ t('闲置') }}</text>
        </view>
        <view class="index-page__quick-item t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="80" @tap="goQuickEntry('checkin')">
          <view class="index-page__quick-tile index-page__quick-tile--violet"><view class="fi fi--md fi-calendar" /></view>
          <text class="index-page__quick-label">{{ t('签到') }}</text>
        </view>
      </view>
    </view>

    <!-- P1-6: 置顶帖区域（仅在“最新”/“热门”tab 且无话题筛选时显示） -->
    <view v-if="topContents.length > 0 && !selectedTopic && sort !== 'follow'" class="index-page__top-section animate-rise">
      <view class="index-page__top-header">
        <text class="index-page__top-title">{{ t('置顶') }}</text>
      </view>
      <scroll-view scroll-x class="index-page__top-scroll" :show-scrollbar="false">
        <view class="index-page__top-list">
          <view v-for="item in topContents" :key="item.contentId" class="index-page__top-item t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="80" @tap="goDetail(item.contentId)">
            <view class="fi fi--xs fi-pin index-page__top-item-pin" />
            <view class="index-page__top-item-content">
              <text class="index-page__top-item-title">{{ item.title }}</text>
              <text class="index-page__top-item-meta">{{ item.nickName }} · {{ t('赞') }}{{ item.upNum }}</text>
            </view>
            <view v-if="item.isSpecial" class="fi fi--xs fi-star-fill index-page__top-item-special" />
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 排序: 分段控件，指示块滑动切换 -->
    <view class="index-page__tabs-wrap">
      <view class="seg">
        <view class="seg__thumb" :style="segThumbStyle" />
        <view v-for="tab in tabs" :key="tab.value"
          :class="['seg__item', { 'seg__item--on': sort === tab.value }]"
          :hover-class="sort === tab.value ? 'none' : 'h-pill'" :hover-stay-time="80"
          @tap="handleSort(tab.value)">
          <text>{{ tab.label }}</text>
        </view>
      </view>

      <!-- 热门话题横栏 -->
      <scroll-view v-if="hotTopics.length > 0" scroll-x class="index-page__topics" :show-scrollbar="false">
        <view class="index-page__topics-inner">
          <text
            :class="['chip', 'index-page__topic-chip', { 'chip--active': selectedTopic === '' }]"
            hover-class="h-pill" :hover-stay-time="80"
            @tap="handleSelectTopic('')"
          >{{ t('全部') }}</text>
          <text
            v-for="topic in hotTopics"
            :key="topic"
            :class="['chip', 'index-page__topic-chip', { 'chip--active': selectedTopic === topic }]"
            hover-class="h-pill" :hover-stay-time="80"
            @tap="handleSelectTopic(topic)"
          >#{{ topic }}</text>
        </view>
      </scroll-view>
    </view>

    <!-- AB1 / P2-1: 话题广场 + 跨校广场入口（两枚并列，取代此前两条通栏描边行） -->
    <view class="index-page__entries">
      <view v-if="hotTopics.length > 0" class="index-page__entry t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="80" @tap="goTopicSquare">
        <view class="index-page__entry-icon index-page__entry-icon--accent"><view class="fi fi--sm fi-label" /></view>
        <text class="index-page__entry-text">{{ t('话题广场') }}</text>
        <view class="fi fi--xs fi-chevron-right index-page__entry-arrow" />
      </view>
      <view class="index-page__entry t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="80" @tap="goCrossSquare">
        <view class="index-page__entry-icon index-page__entry-icon--info"><view class="fi fi--sm fi-globe" /></view>
        <text class="index-page__entry-text">{{ t('跨校广场') }}</text>
        <view class="fi fi--xs fi-chevron-right index-page__entry-arrow" />
      </view>
    </view>

    <!-- 自定义下拉刷新动画 -->
    <view v-if="refreshing" class="index-page__refreshing">
      <view class="index-page__refresh-bars"><view class="index-page__refresh-bar" /><view class="index-page__refresh-bar" /><view class="index-page__refresh-bar" /></view>
      <text class="index-page__refreshing-text">{{ t('正在刷新...') }}</text>
    </view>

    <!-- 骨架屏 -->
    <view v-if="loading" class="index-page__skeleton">
      <Skeleton :loading="true" type="post-list" :count="4" />
    </view>

    <!-- 错误态（首屏加载失败，提供重试） -->
    <ErrorState v-else-if="loadError" :text="t('内容加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />

    <!-- 帖子瀑布流（CSS columns 自动分栏，避免 JS 分栏高度不均衡） -->
    <view v-else-if="contents.length > 0" class="index-page__scroll">
      <view class="index-page__waterfall">
        <PostCard v-for="(item, i) in contents" :key="item.contentId" :content="item" :idx="i"
          @like="(id: string) => handleLike(id)" @collect="(id: string) => handleCollect(id)" />
      </view>
      <view v-if="hasMore" class="index-page__loading"><view class="index-page__loading-dot" /><text>{{ t('加载中...') }}</text></view>
      <view v-else class="index-page__end"><text>{{ t('没有更多了') }}</text></view>
      <!-- IntersectionObserver 哨兵元素 -->
      <view id="load-more-sentinel" class="index-page__sentinel" />
    </view>

    <!-- 空状态 -->
    <EmptyState v-else type="post" :text="t('还没有帖子，快来发第一帖吧！')" :action-text="t('去发帖')" @action="goPublish" />

    <!-- 浮动发帖按钮 -->
    <view class="index-page__fab t-press-out accent-gradient" hover-class="h-fab" :hover-start-time="0" :hover-stay-time="90" @tap="goPublish">
      <view class="fi fi--lg fi-pen index-page__fab-icon" />
    </view>

    <!-- 首次使用引导 -->
    <OnboardingOverlay @finish="onOnboardingFinish" />
  </view>
</template>

<script setup lang="ts">
import { ref, computed, onUnmounted } from 'vue'
import Taro, { usePullDownRefresh, usePageScroll, useReachBottom, useLoad } from '@tarojs/taro'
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

// 分段控件的滑块位置：只改 transform，让浏览器用合成层完成动画
const segThumbStyle = computed(() => {
  const i = Math.max(0, tabs.findIndex(tab => tab.value === sort.value))
  return `transform: translateX(${i * 100}%)`
})

// 导航栏玻璃只在滚动后浮现：首屏顶部与状态栏融为一体，滚起来才有层次
const scrolled = ref(false)
usePageScroll(({ scrollTop }) => {
  // 只在跨越阈值时改 ref：每帧写 ref 会触发整页重渲染，滚动反而掉帧
  const next = scrollTop > 20
  if (next !== scrolled.value) scrolled.value = next
})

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

// 观察者要在首屏数据落地后延时 500ms 才挂上，节点晚渲染/慢网时可能整个漏掉，
// 表现是"翻到最后一页就卡住"。原生触底是零成本的兜底（handleLoadMore 自带锁）。
useReachBottom(() => { handleLoadMore() })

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
/* 全部颜色/圆角/阴影/曲线取自 app.scss 令牌，明暗双通道自动切换。
   页面级原生滚动（原嵌套 scroll-view 会让 sticky 失效、且滚动物理不如原生） */
.index-page {
  min-height: 100vh;
  padding-bottom: calc(var(--safe-bottom) + 180rpx);
  background: var(--bg-primary);

  &__head { padding: 0 var(--space-gutter); }

  &__search {
    display: flex; align-items: center; gap: 12rpx;
    height: 76rpx; padding: 0 26rpx;
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-full);
    box-shadow: var(--shadow-sm);
  }
  &__search-icon { color: var(--text-tertiary); }
  &__search-placeholder { font-size: var(--font-sm); color: var(--text-disabled); }

  /* AG1: 快捷入口 —— 彩色 squircle tile，图标由 .fi 继承 tile 色 */
  &__quick-entry { display: flex; justify-content: space-between; padding: 30rpx 4rpx 18rpx; }
  &__quick-item { display: flex; flex-direction: column; align-items: center; gap: 10rpx; width: 124rpx; }
  &__quick-tile {
    width: 92rpx; height: 92rpx; border-radius: 30rpx;
    display: flex; align-items: center; justify-content: center;
    background: rgba(var(--tile-rgb), 0.11);
    color: rgb(var(--tile-rgb));
    box-shadow: inset 0 0 0 1rpx rgba(var(--tile-rgb), 0.1);
  }
  &__quick-tile--pen { --tile-rgb: 79, 70, 229; }
  &__quick-tile--info { --tile-rgb: 59, 130, 246; }
  &__quick-tile--warn { --tile-rgb: 245, 158, 11; }
  &__quick-tile--price { --tile-rgb: 255, 68, 0; }
  &__quick-tile--violet { --tile-rgb: 124, 58, 237; }
  &__quick-label { font-size: var(--font-2xs); font-weight: 500; color: var(--text-secondary); }

  /* P1-6: 置顶帖区域 */
  &__top-section {
    margin: 10rpx var(--space-gutter) 0; padding: 20rpx 0;
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-xl);
    box-shadow: var(--shadow-sm);
  }
  &__top-header { padding: 0 24rpx 14rpx; }
  &__top-title { font-size: var(--font-2xs); font-weight: 600; letter-spacing: 1rpx; color: var(--text-tertiary); }
  &__top-scroll { white-space: nowrap; }
  &__top-list { display: inline-flex; gap: 12rpx; padding: 0 24rpx; }
  &__top-item {
    display: inline-flex; align-items: center; gap: 12rpx;
    min-width: 380rpx; padding: 18rpx 22rpx;
    background: var(--bg-fill); border-radius: var(--radius-lg);
  }
  &__top-item-pin { color: var(--danger); }
  &__top-item-content { flex: 1; min-width: 0; }
  &__top-item-title { display: block; font-size: var(--font-sm); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 300rpx; }
  &__top-item-meta { display: block; font-size: var(--font-2xs); color: var(--text-tertiary); margin-top: 4rpx; }
  &__top-item-special { color: var(--star); }

  &__tabs-wrap {
    position: sticky; top: calc(var(--status-bar, 0px) + 88rpx); z-index: 90;
    margin-top: 18rpx; padding: 10rpx var(--space-gutter) 12rpx;
    background: var(--bg-primary);
  }
  /* 分段控件本体在 app.scss 的 .seg 工具类（消息页共用同一份） */

  &__topics { white-space: nowrap; margin-top: 6rpx; }
  &__topics-inner { display: inline-flex; gap: 12rpx; padding: 4rpx 0; }
  &__topic-chip { white-space: nowrap; flex-shrink: 0; }

  &__entries { display: flex; gap: 12rpx; padding: 6rpx var(--space-gutter) 0; }
  &__entry {
    flex: 1; min-width: 0;
    display: flex; align-items: center; gap: 12rpx;
    padding: 18rpx 20rpx;
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-lg);
    box-shadow: var(--shadow-sm);
  }
  &__entry-icon {
    width: 44rpx; height: 44rpx; border-radius: 15rpx; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    background: rgba(var(--tile-rgb), 0.12); color: rgb(var(--tile-rgb));
  }
  &__entry-icon--accent { --tile-rgb: 79, 70, 229; }
  &__entry-icon--info { --tile-rgb: 59, 130, 246; }
  &__entry-text { flex: 1; min-width: 0; font-size: var(--font-sm); font-weight: 500; color: var(--text-primary); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
  &__entry-arrow { color: var(--text-disabled); }

  &__skeleton { padding: 20rpx var(--space-gutter) 0; }
  /* 本 style 块不是 scoped，:deep() 在这里会编译成无效选择器（旧规则因此从未生效），
     跨组件覆盖直接写类选择器即可 */
  &__skeleton .skeleton { padding: 0; }
  &__scroll { min-height: 50vh; }
  &__waterfall { column-count: 2; column-gap: 14rpx; padding: 18rpx var(--space-gutter) 0; }
  /* PostCard 在瀑布流中避免被分栏截断 */
  &__waterfall > .post-card { break-inside: avoid; margin-bottom: 14rpx; width: 100%; }

  &__loading, &__end {
    display: flex; align-items: center; justify-content: center; gap: 12rpx;
    padding: 36rpx 0 24rpx; font-size: var(--font-sm); color: var(--text-disabled);
  }
  &__end { position: relative; }
  &__loading-dot {
    width: 28rpx; height: 28rpx; border-radius: 50%;
    border: 3rpx solid var(--border-color);
    border-top-color: var(--accent);
    animation: spin 760ms linear infinite;
  }
  &__sentinel { height: 1rpx; }

  &__refreshing { display: flex; align-items: center; justify-content: center; gap: 14rpx; padding: 24rpx 0; }
  &__refresh-bars { display: flex; align-items: flex-end; gap: 6rpx; height: 26rpx; }
  &__refresh-bar {
    width: 6rpx; height: 26rpx; border-radius: 3rpx;
    background: var(--accent); transform-origin: bottom;
    animation: index-bar 880ms var(--ease-in-out-quart) infinite;
  }
  &__refresh-bar:nth-child(2) { animation-delay: 110ms; }
  &__refresh-bar:nth-child(3) { animation-delay: 220ms; }
  &__refreshing-text { font-size: var(--font-sm); color: var(--text-tertiary); }

  &__fab {
    position: fixed; right: var(--space-lg);
    bottom: calc(var(--safe-bottom) + 140rpx);
    width: 104rpx; height: 104rpx; border-radius: 34rpx;
    display: flex; align-items: center; justify-content: center;
    color: var(--accent-contrast);
    box-shadow: var(--shadow-fab);
    z-index: 100;
  }
}

@keyframes index-bar {
  0%, 100% { transform: scaleY(0.32); opacity: 0.45; }
  50%      { transform: scaleY(1); opacity: 1; }
}
</style>
