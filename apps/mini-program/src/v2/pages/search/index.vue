<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-search feige-page">
    <view class="v2-search__bar">
      <view class="v2-search__field">
        <view class="feige-i feige-i-search-gray v2-search__glyph" />
        <input
          v-model="query"
          class="v2-search__input"
          placeholder="搜索内容关键词"
          confirm-type="search"
          @confirm="handleSearch"
        />
      </view>
      <button
        class="v2-search__go"
        :disabled="state === 'loading' || !query.trim()"
        @tap="handleSearch"
      >搜索</button>
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>搜索中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="handleSearch" />

    <view v-else-if="state === 'empty'" class="v2-search__empty-zone">
      <view class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-search-gray v2-search__empty-glyph" /></view>
        <text class="feige-empty__title">{{ searched ? '没有找到相关内容' : '输入关键词搜索内容' }}</text>
      </view>
      <view v-if="!searched && hotTopics.length > 0" class="v2-search__topics">
        <view class="v2-search__topics-head"><text class="v2-search__topics-title">热门话题</text></view>
        <view class="v2-search__topics-chips">
          <text
            v-for="topic in hotTopics"
            :key="topic.id"
            class="v2-search__chip v2-search__chip--topic"
            @tap="openTopic(topic)"
          ># {{ topic.name }}</text>
        </view>
      </view>
      <view v-if="!searched && history.length > 0" class="v2-search__history">
        <view class="v2-search__history-head">
          <text class="v2-search__history-title">搜索历史</text>
          <text class="v2-search__history-clear" @tap="clearHistory">清空</text>
        </view>
        <view class="v2-search__history-chips">
          <text
            v-for="word in history"
            :key="word"
            class="v2-search__chip"
            @tap="searchFromHistory(word)"
          >{{ word }}</text>
        </view>
      </view>
    </view>

    <view v-else class="v2-search__list">
      <text class="v2-search__summary">共 {{ items.length }} 条结果{{ hasMore ? '，上拉加载更多' : '' }}</text>
      <view
        v-for="item in items"
        :key="item.id"
        class="v2-search__card"
        @tap="openDetail(item.id)"
      >
        <view class="v2-search__card-meta">
          <text class="v2-search__board">{{ item.boardName || '广场' }}</text>
          <text
            v-if="item.author?.handle"
            class="v2-search__author"
            :class="{ 'v2-search__author--link': canOpenAuthor(item) }"
            @tap.stop="openAuthor(item)"
          >@{{ item.author.handle }}</text>
        </view>
        <text v-if="item.title" class="v2-search__title">{{ item.title }}</text>
        <text class="v2-search__body">{{ bodyOf(item) }}</text>
        <!-- 话题 chips（话题系统 v1）：检索列表同 feed 口径，tap 进话题流 -->
        <view v-if="(item.topics?.length ?? 0) > 0" class="v2-search__card-topics" @tap.stop>
          <text
            v-for="topic in item.topics"
            :key="topic.id"
            class="v2-search__chip v2-search__chip--result-topic feige-press"
            @tap="openTopic(topic)"
          ># {{ topic.name }}</text>
        </view>
      </view>
      <view v-if="loadingMore" class="feige-more">正在加载更多…</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="!hasMore" class="feige-more feige-more--end">没有更多结果了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：内容搜索（/api/v2/search/contents）。
 * ES 不可用时服务端自行降级 search_mirror 读取——前端只渲染结果，不感知降级。
 * 空关键词不发请求；结果卡与瀑布流同构，accessGranted=false 渲染认证引导占位。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { searchContents, topicsPager, type Content, type TopicSummary } from '../../services/api/content'
import { errorTextOf, STUDENT_VERIFY_GUIDE_TEXT, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('empty')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const query = ref('')
// 失败重试必须记住搜索词：用户在失败后清空输入框时，"重试"按钮仍应重放上一次搜索
const lastQuery = ref('')
const searched = ref(false)
const items = ref<Content[]>([])
// ---------- 游标分页（论坛 P1-21：此前只拉一页，第 21 条起永远搜不到） ----------
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')

// ---------- 搜索历史（本地最近 10 条，纯客户端无需契约） ----------
const HISTORY_KEY = 'v2_search_history'
const history = ref<string[]>(readHistory())

// ---------- 热门话题（话题系统 v1 入口）：未搜索时展示，失败静默不打扰搜索 ----------
const hotTopics = ref<TopicSummary[]>([])

async function loadHotTopics(): Promise<void> {
  try {
    const first = await topicsPager({ limit: 8 }).next()
    hotTopics.value = first?.items ?? []
  } catch {
    // 话题未配置/接口异常：入口自然缺席，不给搜索页制造错误态
  }
}

function openTopic(topic: { id: string; name: string }): void {
  Taro.navigateTo({ url: `/v2/pages/topic-feed/index?id=${topic.id}&name=${encodeURIComponent(topic.name)}` })
}

function readHistory(): string[] {
  try {
    const raw = Taro.getStorageSync(HISTORY_KEY)
    const parsed = typeof raw === 'string' ? JSON.parse(raw) : []
    return Array.isArray(parsed) ? parsed.filter((word) => typeof word === 'string' && word.trim()).slice(0, 10) : []
  } catch {
    return []
  }
}

function saveHistory(keyword: string): void {
  const next = [keyword, ...history.value.filter((word) => word !== keyword)].slice(0, 10)
  history.value = next
  try {
    Taro.setStorageSync(HISTORY_KEY, JSON.stringify(next))
  } catch {
    // 存储不可用静默：历史是增强功能，不是关键数据
  }
}

function clearHistory(): void {
  history.value = []
  try {
    Taro.removeStorageSync(HISTORY_KEY)
  } catch {
    // 同上：静默
  }
}

function searchFromHistory(word: string): void {
  query.value = word
  void handleSearch()
}

function bodyOf(item: Content): string {
  if (item.accessGranted === false) return STUDENT_VERIFY_GUIDE_TEXT
  return item.excerpt || item.body || ''
}

function openDetail(contentId: string): void {
  if (!contentId) return
  Taro.navigateTo({ url: `/v2/pages/content-detail/index?id=${contentId}` })
}

// 匿名/脱敏作者的 authorId 是稳定别名 ID，不代表真实用户，不给用户主页跳转
function canOpenAuthor(item: Content): boolean {
  return Boolean(item.author && !item.author.anonymous && !item.author.masked && item.author.authorId)
}

function openAuthor(item: Content): void {
  if (!canOpenAuthor(item)) return
  Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${item.author?.authorId ?? ''}` })
}

async function handleSearch(): Promise<void> {
  const keyword = query.value.trim() || lastQuery.value
  if (!keyword || state.value === 'loading') return
  lastQuery.value = keyword
  state.value = 'loading'
  errorText.value = ''
  try {
    const page = await searchContents({ q: keyword, limit: 20 })
    items.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    searched.value = true
    saveHistory(keyword)
    state.value = page.items.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    const info = describePageError(cause, '搜索失败，请稍后重试')
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  const keyword = lastQuery.value
  if (!keyword || !nextCursor.value || loadingMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await searchContents({ q: keyword, limit: 20, cursor: nextCursor.value })
    // 按 id 去重合并：翻页期间新内容入选会造成游标边界漂移
    const merged = new Map(items.value.map((item) => [item.id, item]))
    for (const item of page.items) merged.set(item.id, item)
    items.value = [...merged.values()]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

useReachBottom(() => void loadMore())

defineExpose({
  state,
  errorText,
  query,
  searched,
  items,
  history,
  hotTopics,
  clearHistory,
  handleSearch,
  loadMore,
  hasMore,
  bodyOf,
  openDetail,
  canOpenAuthor,
  openAuthor,
})

onMounted(() => {
  // 初始态即 empty：搜索页没有"自动加载全部"的语义
  void loadHotTopics()
})
</script>

<style lang="scss">
.v2-search {
  min-height: 100vh;
  background: var(--feige-bg);

  &__bar {
    display: flex;
    gap: 16rpx;
    padding: 24rpx 28rpx;
    background: var(--feige-surface);
    border-bottom: 1rpx solid var(--feige-border);
  }
  &__field {
    flex: 1;
    display: flex;
    align-items: center;
    gap: 14rpx;
    height: 76rpx;
    padding: 0 26rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
  }
  &__glyph { width: 30rpx; height: 30rpx; }
  &__input { flex: 1; height: 76rpx; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__go {
    width: 130rpx;
    height: 76rpx;
    line-height: 76rpx;
    padding: 0;
    background: var(--feige-primary-grad);
    color: #fff;
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(27rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__empty-zone { display: flex; flex-direction: column; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__list { padding: 26rpx 28rpx; display: flex; flex-direction: column; gap: 18rpx; }
  &__summary { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__card {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 28rpx;
    display: flex;
    flex-direction: column;
    gap: 12rpx;
    transition: transform 120ms ease;
    &:active { transform: scale(0.99); }
  }
  &__card-meta {
    display: flex;
    gap: 16rpx;
    font-size: calc(23rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__board { color: var(--feige-primary); font-weight: 600; }
  &__author { color: var(--feige-text-secondary); }
  &__author--link { color: var(--feige-primary); font-weight: 600; }
  &__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__body {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    line-height: 1.6;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
  }
  &__history { padding: 8rpx 28rpx 40rpx; display: flex; flex-direction: column; gap: 18rpx; }
  &__topics { padding: 8rpx 28rpx 8rpx; display: flex; flex-direction: column; gap: 18rpx; }
  &__topics-head { display: flex; align-items: center; }
  &__topics-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__topics-chips { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__chip--topic { color: var(--feige-primary); border-color: var(--feige-primary-lighter); }
  &__card-topics { display: flex; flex-wrap: wrap; gap: 12rpx; }
  &__chip--result-topic {
    padding: 6rpx 18rpx;
    background: var(--feige-accent-soft);
    border: 0;
    color: var(--feige-primary);
    font-weight: 600;
  }
  &__history-head { display: flex; justify-content: space-between; align-items: center; }
  &__history-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__history-clear { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__history-chips { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__chip {
    padding: 12rpx 28rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
}
</style>
