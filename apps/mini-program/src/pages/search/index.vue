<template>
  <view class="search-page">
    <CustomNavBar :title="t('搜索')" show-back />

    <!-- P0-5: Tab 切换 — 帖子搜索 / 话题广场 -->
    <view class="search-page__tabs">
      <text
        :class="['search-page__tab', { 'search-page__tab--active': activeTab === 'search' }]"
        @tap="switchTab('search')"
      >{{ t('帖子搜索') }}</text>
      <text
        :class="['search-page__tab', { 'search-page__tab--active': activeTab === 'topic' }]"
        @tap="switchTab('topic')"
      >{{ t('话题广场') }}</text>
    </view>

    <!-- 话题广场内容 -->
    <view v-if="activeTab === 'topic'" class="search-page__topic-square">
      <view v-if="topicLoading" class="search-page__skeleton">
        <Skeleton :loading="true" type="default" :count="4" />
      </view>
      <view v-else>
        <view v-if="topicResults.length > 0" class="search-page__topic-list">
          <view v-for="topic in topicResults" :key="topic.tag" class="search-page__topic-item" @tap="handleSelectTopicTag(topic.tag)">
            <view class="search-page__topic-info">
              <text class="search-page__topic-tag">#{{ topic.tag }}</text>
              <text class="search-page__topic-count">{{ topic.count }} {{ t('篇帖子') }}</text>
            </view>
            <text class="search-page__topic-arrow">›</text>
          </view>
        </view>
        <view v-else class="search-page__no-result">
          <text style="font-size: 80rpx">🏷️</text>
          <text class="search-page__no-result-text">{{ t('暂无话题') }}</text>
        </view>
      </view>
    </view>

    <!-- 帖子搜索内容 -->
    <template v-else>

    <!-- 搜索栏 -->
    <view class="search-page__bar">
      <input
        v-model="keyword"
        class="search-page__input"
        :placeholder="t('搜索帖子、话题...')"
        confirm-type="search"
        :focus="true"
        @confirm="handleSearch"
        @input="handleSuggest"
      />
      <text class="search-page__btn" @tap="handleSearch">{{ t('搜索') }}</text>
    </view>

    <!-- 搜索建议 -->
    <view v-if="suggestions.length > 0 && !searched" class="search-page__suggestions">
      <text
        v-for="sug in suggestions"
        :key="sug"
        class="search-page__suggestion-item"
        @tap="handleSelectSuggestion(sug)"
      >{{ sug }}</text>
    </view>

    <!-- 搜索结果 -->
    <view v-if="searched" class="search-page__results">
      <!-- X1: 结果筛选+排序 -->
      <view v-if="!searching && results.length > 0" class="search-page__filters">
        <text
          v-for="filter in filterOptions"
          :key="filter.value"
          :class="['search-page__filter', { 'search-page__filter--active': activeFilter === filter.value }]"
          @tap="setFilter(filter.value)"
        >{{ filter.label }}</text>
        <view class="search-page__sort">
          <text class="search-page__sort-label" @tap="cycleSort">{{ sortOptions.find(s => s.value === sortBy)?.label }} ▾</text>
        </view>
      </view>
      <!-- 骨架屏 -->
      <view v-if="searching" class="search-page__skeleton">
        <Skeleton :loading="true" type="post-list" :count="4" />
      </view>

      <!-- 结果列表 -->
      <scroll-view v-else-if="results.length > 0" scroll-y class="search-page__scroll" @scrolltolower="loadMore">
        <view class="search-page__waterfall">
          <PostCard v-for="item in sortedResults" :key="item.contentId" :content="item" />
        </view>
        <view v-if="hasMore" class="search-page__loading"><text>{{ t('加载中...') }}</text></view>
        <view v-else class="search-page__end"><text>{{ t('没有更多了') }}</text></view>
      </scroll-view>

      <!-- 无结果 -->
      <view v-else class="search-page__no-result">
        <text style="font-size: 80rpx">🔍</text>
        <text class="search-page__no-result-text">{{ t('未找到相关内容') }}</text>
        <text class="search-page__no-result-hint">{{ t('换个关键词试试吧') }}</text>
        <!-- L2: 智能纠错 -->
        <view v-if="correction" class="search-page__correction">
          <text>{{ t('您是不是想找') }}: </text>
          <text class="search-page__correction-link" @tap="handleSelectSuggestion(correction)">{{ correction }}</text>
        </view>
      </view>
    </view>

    <!-- 搜索发现（未搜索时） -->
    <view v-else class="search-page__discover">
      <!-- 热门搜索 -->
      <view v-if="hotKeywords.length > 0" class="search-page__section">
        <text class="search-page__section-title">🔥 {{ t('热门搜索') }}</text>
        <view class="search-page__tags">
          <text
            v-for="kw in hotKeywords"
            :key="kw"
            class="search-page__tag"
            @tap="handleSelectSuggestion(kw)"
          >{{ kw }}</text>
        </view>
      </view>

      <!-- 搜索历史 -->
      <view v-if="history.length > 0" class="search-page__section">
        <view class="search-page__section-header">
          <text class="search-page__section-title">📋 {{ t('搜索历史') }}</text>
          <text class="search-page__clear-history" @tap="clearHistory">{{ t('清空') }}</text>
        </view>
        <view class="search-page__tags">
          <view
            v-for="(h, idx) in history"
            :key="h"
            class="search-page__tag-wrap"
          >
            <text
              class="search-page__tag search-page__tag--history"
              @tap="handleSelectSuggestion(h)"
            >{{ h }}</text>
            <text class="search-page__tag-delete" @tap.stop="deleteHistoryItem(idx)">×</text>
          </view>
        </view>
      </view>
    </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { ref, computed, onUnmounted } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import PostCard from '@/components/PostCard.vue'
import Skeleton from '@/components/Skeleton.vue'
import { searchApi, contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const router = useRouter()

// P0-5: 话题广场入口修复 — 添加 tab 切换
const activeTab = ref<'search' | 'topic'>(router.params.tab === 'topic' ? 'topic' : 'search')

interface SearchResultItem {
  contentId: string
  title: string
  contentText: string
  coverUrl?: string
  headimgUrl?: string
  nickName?: string
  upNum: number
  commentNum: number
  isLiked: boolean
  createTime?: string // MP-SEARCH-01: 添加 createTime 用于时间排序
}

const keyword = ref('')
const searched = ref(false)
const searching = ref(false)
const results = ref<SearchResultItem[]>([])
const suggestions = ref<string[]>([])
const hotKeywords = ref<string[]>([])
const history = ref<string[]>([])
const hasMore = ref(true)
const page = ref(1)
const activeFilter = ref('all')
const correction = ref('')

// X1: 排序方式
const sortBy = ref<'relevance' | 'time' | 'likes'>('relevance')
const sortOptions = [
  { label: '综合排序', value: 'relevance' as const },
  { label: '最新发布', value: 'time' as const },
  { label: '最多点赞', value: 'likes' as const },
]

// X1: 关键词高亮（工具函数，可在模板中使用）
const _highlightKeyword = (text: string): string => {
  if (!keyword.value.trim() || !text) return text
  const kw = keyword.value.trim()
  // 转义正则特殊字符
  const escaped = kw.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  return text.replace(new RegExp(`(${escaped})`, 'gi'), '【$1】')
}

// X1: 排序后的结果
const sortedResults = computed(() => {
  const list = [...results.value]
  if (sortBy.value === 'time') {
    // MP-SEARCH-01修复: 实现按时间排序（降序），createTime 无效的排到最后
    return list.sort((a, b) => {
      const timeA = new Date(a.createTime || 0).getTime()
      const timeB = new Date(b.createTime || 0).getTime()
      if (isNaN(timeA) && isNaN(timeB)) return 0
      if (isNaN(timeA)) return 1
      if (isNaN(timeB)) return -1
      return timeB - timeA
    })
  } else if (sortBy.value === 'likes') {
    return list.sort((a, b) => (b.upNum || 0) - (a.upNum || 0))
  }
  return list
})

// X1: 循环切换排序方式
const cycleSort = () => {
  const idx = sortOptions.findIndex(s => s.value === sortBy.value)
  const next = sortOptions[(idx + 1) % sortOptions.length]
  sortBy.value = next.value
}

const filterOptions = [
  { label: '全部', value: 'all' as const },
  { label: '热门', value: 'hot' as const },
  { label: '最新', value: 'new' as const },
  { label: '图文', value: 'image' as const },
]

const setFilter = (filter: 'all' | 'hot' | 'new' | 'image') => {
  activeFilter.value = filter
  handleSearch()
}

const HISTORY_KEY = 'feige_search_history'

let suggestTimer: ReturnType<typeof setTimeout> | null = null
// 修复: 请求 ID 追踪，防止快速搜索时旧请求覆盖新结果
let searchRequestId = 0

const loadHistory = () => {
  try {
    const raw = Taro.getStorageSync(HISTORY_KEY)
    if (Array.isArray(raw)) history.value = raw
  } catch { /* ignore */ }
}

const saveHistory = (kw: string) => {
  const trimmed = kw.trim()
  if (!trimmed) return
  // 去重，最新在前
  history.value = [trimmed, ...history.value.filter(h => h !== trimmed)].slice(0, 15)
  try { Taro.setStorageSync(HISTORY_KEY, history.value) } catch { /* ignore */ }
}

const clearHistory = () => {
  history.value = []
  try { Taro.removeStorageSync(HISTORY_KEY) } catch { /* ignore */ }
}

// L2: 删除单条历史
const deleteHistoryItem = (index: number) => {
  history.value.splice(index, 1)
  try { Taro.setStorageSync(HISTORY_KEY, history.value) } catch { /* ignore */ }
}

// L2: 智能纠错 — 简单编辑距离检查
const findCorrection = (kw: string): string => {
  if (!hotKeywords.value || hotKeywords.value.length === 0) return ''
  for (const hot of hotKeywords.value) {
    // 检查是否只差一个字
    if (Math.abs(hot.length - kw.length) <= 1) {
      let diff = 0
      const minLen = Math.min(hot.length, kw.length)
      for (let i = 0; i < minLen; i++) {
        if (hot[i] !== kw[i]) diff++
        if (diff > 1) break
      }
      diff += Math.abs(hot.length - kw.length)
      if (diff === 1) return hot
    }
  }
  return ''
}

useLoad(async () => {
  loadHistory()
  try { hotKeywords.value = await searchApi.hotKeywords(auth.schoolId) } catch { /* ignore */ }
  // P0-5: 如果 tab=topic，加载话题列表
  if (activeTab.value === 'topic') {
    await loadTopicList()
  }
})

const handleSuggest = () => {
  if (suggestTimer) clearTimeout(suggestTimer)
  suggestTimer = setTimeout(async () => {
    const kw = keyword.value.trim()
    if (kw.length < 1) { suggestions.value = []; return }
    try { suggestions.value = await searchApi.suggest(kw) } catch { suggestions.value = [] }
  }, 300)
}

const handleSearch = async () => {
  const kw = keyword.value.trim()
  if (!kw) { Taro.showToast({ title: t('请输入搜索内容'), icon: 'none' }); return }
  suggestions.value = []
  searched.value = true
  searching.value = true
  page.value = 1
  saveHistory(kw)
  await doSearch(kw, 1)
}

const doSearch = async (kw: string, pageNum: number) => {
  // 修复: 竞态条件防护
  const currentRequestId = ++searchRequestId
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      keyword: kw,
      schoolId: auth.schoolId,
      page: pageNum,
      pageSize: 10,
    }
    // L2: 筛选条件
    if (activeFilter.value === 'hot') params.requestType = 'hot'
    else if (activeFilter.value === 'new') params.requestType = 'new'
    else if (activeFilter.value === 'image') params.contentType = 1

    const res = await searchApi.content(params) as unknown as { list: SearchResultItem[]; hasMore: boolean }
    if (currentRequestId !== searchRequestId) return // 已有新请求，放弃当前结果
    const list = res.list || []
    results.value = pageNum === 1 ? list : [...results.value, ...list]
    hasMore.value = res.hasMore
    page.value = pageNum
    // L2: 无结果时尝试智能纠错
    if (list.length === 0 && pageNum === 1) {
      correction.value = findCorrection(kw)
    } else {
      correction.value = ''
    }
  } catch {
    if (currentRequestId === searchRequestId) Taro.showToast({ title: t('搜索失败'), icon: 'none' })
  } finally {
    if (currentRequestId === searchRequestId) searching.value = false
  }
}

const loadMore = () => {
  if (hasMore.value && !searching.value) {
    doSearch(keyword.value.trim(), page.value + 1)
  }
}

// P0-5: 话题广场相关
const topicLoading = ref(false)
const topicResults = ref<{ tag: string; count: number }[]>([])

const loadTopicList = async () => {
  topicLoading.value = true
  try {
    const tags = await contentApi.getHotTopics(20) as unknown as string[]
    // 按热度排序，这里简化处理：后端已按热度返回
    topicResults.value = tags.map(tag => ({ tag, count: 0 }))
  } catch {
    topicResults.value = []
  } finally {
    topicLoading.value = false
  }
}

const switchTab = (tab: 'search' | 'topic') => {
  if (activeTab.value === tab) return
  activeTab.value = tab
  if (tab === 'topic' && topicResults.value.length === 0) {
    loadTopicList()
  }
}

const handleSelectTopicTag = (tag: string) => {
  // 选择话题后切换到搜索 tab 并搜索该话题
  activeTab.value = 'search'
  keyword.value = tag
  handleSearch()
}

const handleSelectSuggestion = (sug: string) => {
  keyword.value = sug
  handleSearch()
}

// 修复: 组件卸载时清除定时器，防止内存泄漏
onUnmounted(() => {
  if (suggestTimer) { clearTimeout(suggestTimer); suggestTimer = null }
})
</script>

<style lang="scss">
.search-page {
  min-height: 100vh; background: #f5f5f5;
  &__tabs { display: flex; background: #fff; border-bottom: 1rpx solid #f0f0f0; }
  &__tab { flex: 1; text-align: center; padding: 20rpx 0; font-size: 28rpx; color: #999; position: relative; }
  &__tab--active { color: #4f46e5; font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 6rpx; background: #4f46e5; border-radius: 3rpx; } }
  &__topic-square { padding: 16rpx; }
  &__topic-list { background: #fff; border-radius: 16rpx; overflow: hidden; }
  &__topic-item { display: flex; align-items: center; justify-content: space-between; padding: 24rpx; border-bottom: 1rpx solid #f5f5f5; }
  &__topic-info { display: flex; flex-direction: column; gap: 8rpx; }
  &__topic-tag { font-size: 30rpx; font-weight: 600; color: #4f46e5; }
  &__topic-count { font-size: 22rpx; color: #999; }
  &__topic-arrow { font-size: 36rpx; color: #ccc; }
  &__bar { display: flex; align-items: center; padding: 16rpx 24rpx; background: #fff; gap: 16rpx; }
  &__input { flex: 1; height: 72rpx; background: #f5f5f5; border-radius: 36rpx; padding: 0 28rpx; font-size: 28rpx; }
  &__btn { font-size: 28rpx; color: #4f46e5; font-weight: 600; padding: 0 8rpx; }
  &__suggestions { background: #fff; padding: 8rpx 24rpx; }
  &__suggestion-item { display: block; padding: 20rpx 0; font-size: 28rpx; color: #333; border-bottom: 1rpx solid #f5f5f5; }
  &__results { margin-top: 8rpx; }
  &__skeleton { padding: 16rpx; }
  &__scroll { height: calc(100vh - 160rpx); }
  &__waterfall { column-count: 2; column-gap: 16rpx; padding: 16rpx; }
  &__waterfall > :deep(.post-card) { break-inside: avoid; margin-bottom: 16rpx; display: inline-block; width: 100%; }
  &__loading, &__end { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
  &__no-result { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__no-result-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__no-result-hint { font-size: 24rpx; color: #ccc; margin-top: 8rpx; }
  &__correction { margin-top: 16rpx; font-size: 26rpx; color: #999; }
  &__correction-link { color: #4f46e5; font-weight: 600; }
  &__filters { display: flex; gap: 16rpx; padding: 16rpx 24rpx; background: #fff; overflow-x: auto; }
  &__filter { flex-shrink: 0; padding: 8rpx 24rpx; font-size: 24rpx; color: #666; background: #f5f5f5; border-radius: 20rpx; }
  &__filter--active { color: #fff; background: #4f46e5; font-weight: 600; }
  &__tag-wrap { position: relative; }
  &__tag-delete { position: absolute; top: -8rpx; right: -8rpx; width: 32rpx; height: 32rpx; background: #ccc; color: #fff; border-radius: 50%; font-size: 20rpx; display: flex; align-items: center; justify-content: center; }
  &__discover { padding: 24rpx; }
  &__section { margin-bottom: 32rpx; }
  &__section-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16rpx; }
  &__section-title { font-size: 28rpx; font-weight: 600; color: #333; display: block; margin-bottom: 16rpx; }
  &__clear-history { font-size: 24rpx; color: #999; }
  &__tags { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__tag { display: inline-block; padding: 12rpx 28rpx; font-size: 26rpx; color: #4f46e5; background: #f3f4ff; border-radius: 24rpx; }
  &__tag--history { color: #666; background: #f5f5f5; }
}

@media (prefers-color-scheme: dark) {
  .search-page {
    background: #121212;
    &__bar { background: #1e1e1e; }
    &__tabs { background: #1e1e1e; border-bottom-color: #333; }
  &__tab { color: #888; }
  &__tab--active { color: #818cf8; &::after { background: #818cf8; } }
  &__topic-list { background: #1e1e1e; }
  &__topic-item { border-bottom-color: #333; }
  &__topic-tag { color: #818cf8; }
  &__topic-count { color: #666; }
  &__topic-arrow { color: #444; }
  &__input { background: #2a2a2a; color: #ccc; }
    &__btn { color: #818cf8; }
    &__suggestions { background: #1e1e1e; }
    &__suggestion-item { color: #ccc; border-bottom-color: #333; }
    &__no-result-text { color: #888; }
    &__section-title { color: #f5f5f5; }
    &__clear-history { color: #666; }
    &__tag { color: #818cf8; background: #312e81; }
    &__tag--history { color: #aaa; background: #2a2a2a; }
    &__filters { background: #1e1e1e; }
    &__filter { color: #aaa; background: #2a2a2a; }
    &__filter--active { color: #fff; background: #4f46e5; }
    &__correction { color: #888; }
    &__correction-link { color: #818cf8; }
  }
}
</style>
