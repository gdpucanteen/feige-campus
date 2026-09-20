<template>
  <view class="search-page">
    <CustomNavBar :title="t('搜索')" show-back />

    <!-- P1-3: Tab 切换 — 帖子 / 用户 / 板块 / 话题（复用全局 .seg 分段控件） -->
    <view class="search-page__tabs">
      <view class="seg" :style="`--seg-part: ${1 / pageTabs.length}`">
        <view class="seg__thumb" :style="segThumbStyle" />
        <text
          v-for="tab in pageTabs"
          :key="tab.value"
          :class="['seg__item', { 'seg__item--on': activeTab === tab.value }]"
          :hover-class="activeTab === tab.value ? 'none' : 'h-pill'" :hover-stay-time="80"
          @tap="switchTab(tab.value)"
        >{{ tab.label }}</text>
      </view>
    </view>

    <!-- 用户搜索结果 -->
    <view v-if="activeTab === 'user'" class="search-page__user-panel">
      <view class="search-page__bar">
        <input
          v-model="keyword"
          class="search-page__input"
          :placeholder="t('搜索用户昵称...')"
          confirm-type="search"
          @confirm="loadUsers"
        />
        <text class="search-page__btn t-press" hover-class="h-pill" :hover-stay-time="80" @tap="loadUsers">{{ t('搜索') }}</text>
      </view>
      <view v-if="userSearching" class="search-page__skeleton">
        <Skeleton :loading="true" type="user-list" :count="4" />
      </view>
      <!-- P1-15: 错误态 -->
      <ErrorState v-else-if="userError" size="small" :text="t('用户搜索失败')" :retry-text="t('重新搜索')" @retry="loadUsers" />
      <view v-else-if="userResults.length > 0" class="search-page__topic-list">
        <view v-for="u in userResults" :key="u.userId" class="search-page__topic-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goUserHome(u.userId)">
          <view class="search-page__user-row">
            <image class="search-page__user-avatar" :src="ossImage(u.headimgUrl, 96, 96)" mode="aspectFill" />
            <view class="search-page__topic-info">
              <text class="search-page__topic-tag">{{ u.nickName }}</text>
              <text class="search-page__topic-count">{{ levelEmoji(u.scores) }} {{ t('等级积分') }} {{ u.scores ?? 0 }}</text>
            </view>
          </view>
          <view class="fi fi--sm fi-chevron-right search-page__topic-arrow" />
        </view>
      </view>
      <EmptyState v-else-if="userSearched" type="user" :text="t('未找到相关用户')" :hint="t('换个昵称试试吧')" />
    </view>

    <!-- 板块搜索 -->
    <view v-else-if="activeTab === 'plate'" class="search-page__user-panel">
      <view class="search-page__bar">
        <input
          v-model="plateKeyword"
          class="search-page__input"
          :placeholder="t('搜索板块名称...')"
          confirm-type="search"
        />
        <text class="search-page__btn t-press" hover-class="h-pill" :hover-stay-time="80" @tap="loadPlates">{{ t('刷新') }}</text>
      </view>
      <view v-if="plateLoading" class="search-page__skeleton">
        <Skeleton :loading="true" type="user-list" :count="4" />
      </view>
      <!-- P1-15: 错误态 -->
      <ErrorState v-else-if="plateError" size="small" :text="t('板块加载失败')" :retry-text="t('重新加载')" @retry="loadPlates" />
      <view v-else-if="filteredPlates.length > 0" class="search-page__topic-list">
        <view v-for="p in filteredPlates" :key="p.plateId" class="search-page__topic-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goPlateDetail(String(p.plateId))">
          <view class="search-page__user-row">
            <image class="search-page__user-avatar" :src="ossImage(p.portraitUrl, 96, 96)" mode="aspectFill" />
            <view class="search-page__topic-info">
              <text class="search-page__topic-tag">{{ p.name }}</text>
              <text class="search-page__topic-count">{{ p.contentNum || 0 }} {{ t('篇内容') }} · {{ p.userNum || 0 }} {{ t('成员') }}</text>
            </view>
          </view>
          <view class="fi fi--sm fi-chevron-right search-page__topic-arrow" />
        </view>
      </view>
      <EmptyState v-else type="plate" :text="t('未找到相关板块')" />
    </view>

    <!-- 话题广场内容 -->
    <view v-else-if="activeTab === 'topic'" class="search-page__topic-square">
      <view v-if="topicLoading" class="search-page__skeleton">
        <Skeleton :loading="true" type="default" :count="4" />
      </view>
      <!-- P1-15: 错误态 -->
      <ErrorState v-else-if="topicError" size="small" :text="t('话题加载失败')" :retry-text="t('重新加载')" @retry="loadTopicList" />
      <view v-else>
        <view v-if="topicResults.length > 0" class="search-page__topic-list">
          <view v-for="topic in topicResults" :key="topic.tag" class="search-page__topic-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goTopicDetail(topic.tag)">
            <view class="search-page__topic-info">
              <text class="search-page__topic-tag">#{{ topic.tag }}</text>
              <text class="search-page__topic-count">{{ topic.count }} {{ t('篇帖子') }}</text>
            </view>
            <view class="fi fi--sm fi-chevron-right search-page__topic-arrow" />
          </view>
        </view>
        <EmptyState v-else type="topic" :text="t('暂无话题')" />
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
      <text class="search-page__btn t-press" hover-class="h-pill" :hover-stay-time="80" @tap="handleSearch">{{ t('搜索') }}</text>
    </view>

    <!-- 搜索建议 -->
    <view v-if="suggestions.length > 0 && !searched" class="search-page__suggestions">
      <text
        v-for="sug in suggestions"
        :key="sug"
        class="search-page__suggestion-item t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleSelectSuggestion(sug)">{{ sug }}</text>
    </view>

    <!-- 搜索结果 -->
    <view v-if="searched" class="search-page__results">
      <!-- X1: 排序（前端本地排序，基于已加载结果） -->
      <view v-if="!searching && results.length > 0" class="search-page__filters">
        <view class="search-page__sort">
          <text class="search-page__sort-label t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="cycleSort">{{ sortOptions.find(s => s.value === sortBy)?.label }} ▾</text>
        </view>
      </view>
      <!-- 骨架屏 -->
      <view v-if="searching" class="search-page__skeleton">
        <Skeleton :loading="true" type="post-list" :count="4" />
      </view>

      <!-- P1-15: 错误态（搜索失败，可重试） -->
      <ErrorState v-else-if="searchError" :text="t('搜索失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新搜索')" @retry="handleSearch" />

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
        <EmptyState type="search" :text="t('未找到相关内容')" :hint="t('换个关键词试试吧')" />
        <!-- L2: 智能纠错 -->
        <view v-if="correction" class="search-page__correction">
          <text>{{ t('您是不是想找') }}: </text>
          <text class="search-page__correction-link t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleSelectSuggestion(correction)">{{ correction }}</text>
        </view>
      </view>
    </view>

    <!-- 搜索发现（未搜索时） -->
    <view v-else class="search-page__discover">
      <!-- 热门搜索 -->
      <view v-if="hotKeywords.length > 0" class="search-page__section">
        <view class="search-page__section-title"><view class="fi fi--xs fi-flame" /><text>{{ t('热门搜索') }}</text></view>
        <view class="search-page__tags">
          <text
            v-for="kw in hotKeywords"
            :key="kw"
            class="search-page__tag t-press"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleSelectSuggestion(kw)">{{ kw }}</text>
        </view>
      </view>

      <!-- 搜索历史 -->
      <view v-if="history.length > 0" class="search-page__section">
        <view class="search-page__section-header">
          <view class="search-page__section-title u-inline-row"><view class="fi fi--xs fi-clipboard" /><text>{{ t('搜索历史') }}</text></view>
          <text class="search-page__clear-history t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="clearHistory">{{ t('清空') }}</text>
        </view>
        <view class="search-page__tags">
          <view
            v-for="(h, idx) in history"
            :key="h"
            class="search-page__tag-wrap"
          >
            <text
              class="search-page__tag search-page__tag--history t-press"
              hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleSelectSuggestion(h)">{{ h }}</text>
            <text class="search-page__tag-delete t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="deleteHistoryItem(idx)">×</text>
          </view>
        </view>
      </view>
    </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { ref, computed, onUnmounted } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import PostCard from '@/components/PostCard.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
import { searchApi, contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const router = useRouter()

// P1-3: 四Tab — 帖子/用户/板块/话题
type SearchTab = 'search' | 'user' | 'plate' | 'topic'
const activeTab = ref<SearchTab>(router.params.tab === 'topic' ? 'topic' : 'search')
const pageTabs = [
  { label: t('帖子'), value: 'search' as const },
  { label: t('用户'), value: 'user' as const },
  { label: t('板块'), value: 'plate' as const },
  { label: t('话题'), value: 'topic' as const },
]
const segThumbStyle = computed(
  () => `transform: translateX(${Math.max(0, pageTabs.findIndex(tab => tab.value === activeTab.value)) * 100}%)`)

interface SearchResultItem {
  contentId: string
  title: string
  contentText: string
  coverUrl?: string
  headimgUrl?: string
  nickName?: string
  upNum: number
  commentNum: number
  /** BUG-7修复: 后端 Content 实体字段为 liked */
  liked?: boolean
  createTime?: string // MP-SEARCH-01: 添加 createTime 用于时间排序
}

const keyword = ref('')
const searched = ref(false)
const searching = ref(false)
// P1-15: 四个 tab 各自的错误态（内联 ErrorState + 重试，替代纯 toast）
const searchError = ref(false)
const userError = ref(false)
const plateError = ref(false)
const topicError = ref(false)
const results = ref<SearchResultItem[]>([])
const suggestions = ref<string[]>([])
const hotKeywords = ref<string[]>([])
const history = ref<string[]>([])
const hasMore = ref(true)
const page = ref(1)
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

// BUG-18修复: 后端 SearchController.searchContent 仅接受 keyword/page/pageSize/searchDuration/userId，
// requestType=hot/new、contentType=1 均被忽略（且本项目 contentType=1 是投票帖语义），
// "热门/最新/图文"筛选为假功能，已移除；仅保留前端本地排序（综合/最新/最多点赞）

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
  // BUG-28修复: dynamic 页 SearchBarBlock 跳转时会携带 keyword 参数，此前搜索页不读取，
  // 导致关键词未自动执行搜索
  const kw = (router.params.keyword || '').trim()
  if (kw) {
    keyword.value = kw
    handleSearch()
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
  searchError.value = false
  page.value = 1
  saveHistory(kw)
  await doSearch(kw, 1)
}

const doSearch = async (kw: string, pageNum: number) => {
  // 修复: 竞态条件防护
  const currentRequestId = ++searchRequestId
  const PAGE_SIZE = 10
  try {
    // BUG-18修复: 仅传后端识别的参数，不再发送被忽略的 requestType/contentType
    const params: Record<string, string | number | boolean | undefined> = {
      keyword: kw,
      schoolId: auth.schoolId,
      page: pageNum,
      pageSize: PAGE_SIZE,
    }

    const res = await searchApi.content(params) as unknown as { list: SearchResultItem[]; hasMore?: boolean }
    if (currentRequestId !== searchRequestId) return // 已有新请求，放弃当前结果
    const list = res.list || []
    results.value = pageNum === 1 ? list : [...results.value, ...list]
    // BUG-6修复: /v1/search/content 返回裸 Map{list,total,page,pageSize,source}，无 hasMore 键，
    // 此前 hasMore 恒为 undefined 导致分页失效；改用「本页条数 = pageSize」判断
    hasMore.value = list.length >= PAGE_SIZE
    page.value = pageNum
    // L2: 无结果时尝试智能纠错
    if (list.length === 0 && pageNum === 1) {
      correction.value = findCorrection(kw)
    } else {
      correction.value = ''
    }
  } catch {
    if (currentRequestId === searchRequestId) {
      // P1-15: 首页失败 → 内联错误态；加载更多失败 → toast
      if (pageNum === 1) searchError.value = true
      else Taro.showToast({ title: t('搜索失败'), icon: 'none' })
    }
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
  topicError.value = false
  try {
    // P0-10: 改用 topics/hot 端点，返回 Topic 对象（含真实 postCount）
    const topics = await contentApi.getHotTopicsV2(20) as unknown as Array<{ name?: string; postCount?: number }>
    topicResults.value = (topics || [])
      .filter(tp => tp && tp.name)
      .map(tp => ({ tag: String(tp.name), count: tp.postCount || 0 }))
  } catch {
    topicResults.value = []
    topicError.value = true
  } finally {
    topicLoading.value = false
  }
}

const switchTab = (tab: SearchTab) => {
  if (activeTab.value === tab) return
  activeTab.value = tab
  if (tab === 'topic' && topicResults.value.length === 0) {
    loadTopicList()
  } else if (tab === 'plate' && plateList.value.length === 0) {
    loadPlates()
  }
}

// ============ P1-3: 用户/板块搜索 ============
const userResults = ref<Array<{ userId: string; nickName?: string; headimgUrl?: string; scores?: number }>>([])
const userSearching = ref(false)
const userSearched = ref(false)

const loadUsers = async () => {
  const kw = keyword.value.trim()
  if (!kw || userSearching.value) return
  userSearching.value = true
  userSearched.value = true
  userError.value = false
  try {
    userResults.value = (await searchApi.user(kw)) || []
  } catch {
    userResults.value = []
    userError.value = true
  } finally {
    userSearching.value = false
  }
}

const levelEmoji = (scores?: number): string => {
  const s = scores ?? 0
  if (s >= 6000) return '🦅'
  if (s >= 3000) return '💎'
  if (s >= 1500) return '👑'
  if (s >= 700) return '🏅'
  if (s >= 300) return '🌟'
  if (s >= 100) return '⭐'
  return '🌱'
}

interface PlateRow {
  plateId?: string | number
  name?: string
  portraitUrl?: string
  introduction?: string
  contentNum?: number
  userNum?: number
}
const plateList = ref<PlateRow[]>([])
const plateKeyword = ref('')
const plateLoading = ref(false)
const filteredPlates = computed(() => {
  const kw = plateKeyword.value.trim().toLowerCase()
  if (!kw) return plateList.value
  return plateList.value.filter(p =>
    (p.name && p.name.toLowerCase().includes(kw)) ||
    (p.introduction && p.introduction.toLowerCase().includes(kw)))
})

const loadPlates = async () => {
  if (plateLoading.value) return
  plateLoading.value = true
  plateError.value = false
  try {
    plateList.value = (await contentApi.getPlates(auth.schoolId || 1, 0)) as unknown as PlateRow[] || []
  } catch {
    plateList.value = []
    plateError.value = true
  } finally {
    plateLoading.value = false
  }
}

const goUserHome = (userId: string) => {
  if (userId) Taro.navigateTo({ url: `/pages/user-home/index?userId=${userId}` })
}

const goPlateDetail = (plateId: string) => {
  if (plateId) Taro.navigateTo({ url: `/package_misc/pages/plate-detail/index?plateId=${plateId}` })
}

// P1-11: 话题聚合页
const goTopicDetail = (tag: string) => {
  if (tag) Taro.navigateTo({ url: `/package_misc/pages/topic-detail/index?name=${encodeURIComponent(tag)}` })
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
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.search-page {
  min-height: 100vh; background: var(--bg-primary);
  padding-bottom: calc(var(--safe-bottom) + 24rpx);
  /* Tab 本体是全局 .seg，这里只给留白 */
  &__tabs { padding: 14rpx var(--space-gutter) 10rpx; }
  &__topic-square { padding: 8rpx var(--space-gutter); }
  &__topic-list {
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-xl);
    box-shadow: var(--shadow-sm);
    overflow: hidden;
  }
  &__topic-item { display: flex; align-items: center; justify-content: space-between; padding: 26rpx 28rpx; border-bottom: var(--hairline) solid var(--border-light); }
  &__topic-item:last-child { border-bottom: none; }
  &__topic-info { display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__topic-tag { font-size: var(--font-md); font-weight: 600; letter-spacing: -0.3rpx; color: var(--text-primary); }
  &__topic-count { font-size: var(--font-sm); color: var(--text-tertiary); font-variant-numeric: tabular-nums; }
  &__topic-arrow { color: var(--text-disabled); flex-shrink: 0; margin-left: 12rpx; }
  &__user-panel { padding: 8rpx var(--space-gutter); }
  &__user-row { display: flex; align-items: center; gap: 16rpx; flex: 1; min-width: 0; }
  &__user-avatar { width: 80rpx; height: 80rpx; border-radius: 50%; background: var(--bg-fill); box-shadow: 0 0 0 1rpx var(--border-light); flex-shrink: 0; }
  &__bar { display: flex; align-items: center; padding: 16rpx 0; gap: 16rpx; }
  &__input { flex: 1; height: 76rpx; background: var(--bg-card); border: var(--hairline) solid var(--border-light); border-radius: var(--radius-full); padding: 0 28rpx; font-size: var(--font-md); color: var(--text-primary); box-shadow: var(--shadow-sm); }
  &__btn { font-size: var(--font-md); color: var(--accent); font-weight: 600; padding: 8rpx 12rpx; border-radius: var(--radius-sm); }
  &__suggestions { background: var(--bg-card); padding: 8rpx 24rpx; border-radius: var(--radius-lg); }
  &__suggestion-item { display: block; padding: 22rpx 0; font-size: var(--font-md); color: var(--text-primary); border-bottom: var(--hairline) solid var(--border-light); }
  &__results { margin-top: 8rpx; }
  &__skeleton { padding: 16rpx var(--space-gutter); }
  &__scroll { height: calc(100vh - 200rpx); }
  &__waterfall { column-count: 2; column-gap: 14rpx; padding: 4rpx var(--space-gutter) 0; }
  /* 本页 style 非 scoped，:deep() 会编译成无效选择器（旧规则从未生效），直接写类名 */
  &__waterfall > .post-card { break-inside: avoid; margin-bottom: 14rpx; width: 100%; }
  &__loading, &__end { text-align: center; padding: 28rpx; font-size: var(--font-sm); color: var(--text-disabled); }
  &__no-result { display: flex; flex-direction: column; align-items: center; padding: 40rpx 0; }
  &__correction { margin-top: 16rpx; font-size: var(--fs-26); color: var(--text-tertiary); padding-bottom: 60rpx; }
  &__correction-link { color: var(--accent); font-weight: 600; }
  &__filters { display: flex; gap: 16rpx; padding: 16rpx 24rpx; background: var(--bg-card); overflow-x: auto; }
  &__filter { flex-shrink: 0; padding: 8rpx 24rpx; font-size: var(--fs-24); color: var(--text-secondary); background: var(--bg-hover); border-radius: 20rpx; }
  &__filter--active { color: var(--accent-contrast); background: var(--accent); font-weight: 600; }
  &__tag-wrap { position: relative; }
  &__tag-delete { position: absolute; top: -8rpx; right: -8rpx; width: 32rpx; height: 32rpx; background: var(--border-dark); color: var(--accent-contrast); border-radius: 50%; font-size: var(--fs-20); display: flex; align-items: center; justify-content: center; }
  &__discover { padding: 24rpx; }
  &__section { margin-bottom: 32rpx; }
  &__section-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16rpx; }
  &__section-title { display: flex; align-items: center; gap: 6rpx; font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); margin-bottom: 16rpx; }
  &__clear-history { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__tags { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__tag { display: inline-block; padding: 12rpx 28rpx; font-size: var(--fs-26); color: var(--accent); background: var(--accent-bg); border-radius: 24rpx; }
  &__tag--history { color: var(--text-secondary); background: var(--bg-hover); }
}
</style>
