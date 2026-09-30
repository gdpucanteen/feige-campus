<template>
  <view class="v2-search">
    <view class="v2-search__bar">
      <input
        v-model="query"
        class="v2-search__input"
        placeholder="搜索内容关键词"
        confirm-type="search"
        @confirm="handleSearch"
      />
      <button
        class="v2-search__go"
        :disabled="state === 'loading' || !query.trim()"
        @tap="handleSearch"
      >搜索</button>
    </view>

    <view v-if="state === 'loading'" class="v2-search__phase">搜索中…</view>

    <view v-else-if="state === 'error'" class="v2-search__phase v2-search__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-search__retry" @tap="handleSearch">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-search__phase">
      {{ searched ? '没有找到相关内容' : '输入关键词搜索内容' }}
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
      </view>
      <view v-if="loadingMore" class="v2-search__phase v2-search__phase--more">正在加载更多…</view>
      <view v-else-if="moreError" class="v2-search__phase v2-search__phase--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="!hasMore" class="v2-search__phase v2-search__phase--more">没有更多结果了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容搜索（/api/v2/search/contents）。
 * ES 不可用时服务端自行降级 search_mirror 读取——前端只渲染结果，不感知降级。
 * 空关键词不发请求；结果卡与瀑布流同构，accessGranted=false 渲染认证引导占位。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { searchContents } from '../../services/api/content'
import type { Content } from '../../services/api/content'
import { errorTextOf, STUDENT_VERIFY_GUIDE_TEXT, type PagePhase } from '../shared/page-utils'

const state = ref<PagePhase>('empty')
const errorText = ref('')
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
    errorText.value = errorTextOf(cause, '搜索失败，请稍后重试')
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
})
</script>

<style lang="scss">
.v2-search {
  min-height: 100vh;
  background: #f5f6fa;

  &__bar {
    display: flex;
    gap: 16rpx;
    padding: 24rpx;
    background: #fff;
  }
  &__input {
    flex: 1;
    height: 76rpx;
    padding: 0 24rpx;
    border: 2rpx solid #e5e6eb;
    border-radius: 38rpx;
    font-size: 28rpx;
    box-sizing: border-box;
  }
  &__go {
    width: 130rpx;
    height: 76rpx;
    line-height: 76rpx;
    background: #4f46e5;
    color: #fff;
    border-radius: 38rpx;
    font-size: 28rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__phase { padding: 160rpx 0; text-align: center; color: #666; &--error { color: #d03050; } &--more { padding: 24rpx 0; } }
  &__list { padding: 24rpx; display: flex; flex-direction: column; gap: 20rpx; }
  &__summary { font-size: 24rpx; color: #86909c; }
  &__card {
    background: #fff;
    border-radius: 16rpx;
    padding: 24rpx;
    display: flex;
    flex-direction: column;
    gap: 12rpx;
  }
  &__card-meta {
    display: flex;
    gap: 16rpx;
    font-size: 24rpx;
    color: #86909c;
  }
  &__board { color: #4f46e5; }
  &__author { color: #4e5969; }
  &__author--link { color: #4f46e5; text-decoration: underline; text-underline-offset: 4rpx; }
  &__title { font-size: 30rpx; font-weight: 600; color: #1d2129; }
  &__body {
    font-size: 26rpx;
    color: #4e5969;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
  }
  &__retry { margin: 16rpx 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
  &__history { padding: 24rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__history-head { display: flex; justify-content: space-between; align-items: center; }
  &__history-title { font-size: 26rpx; font-weight: 600; color: #1d2129; }
  &__history-clear { font-size: 24rpx; color: #86909c; }
  &__history-chips { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__chip {
    padding: 10rpx 24rpx; background: #fff; border-radius: 28rpx;
    font-size: 24rpx; color: #4e5969;
  }
}
</style>
