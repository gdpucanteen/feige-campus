<template>
  <view class="v2-feed">
    <view class="v2-feed__tabs">
      <view
        v-for="tab in TABS"
        :key="tab.key"
        class="v2-feed__tab"
        :class="{ 'v2-feed__tab--active': activeTab === tab.key }"
        @tap="switchTab(tab.key)"
      >
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <view v-if="state === 'loading'" class="v2-feed__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-feed__phase v2-feed__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-feed__retry" @tap="load">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-feed__phase">暂无内容，来发第一条吧</view>

    <view v-else class="v2-feed__list">
      <view
        v-for="item in items"
        :key="item.id"
        class="v2-feed__card"
        @tap="openDetail(item.id)"
      >
        <view class="v2-feed__card-meta">
          <text class="v2-feed__board">{{ item.boardName || '广场' }}</text>
          <text v-if="item.author?.handle" class="v2-feed__author">
            @{{ item.author.handle }}
            <text v-if="item.author?.verification === 'VERIFIED'" class="v2-feed__badge">认证</text>
          </text>
        </view>
        <text v-if="item.title" class="v2-feed__title">{{ item.title }}</text>
        <text class="v2-feed__body">{{ bodyOf(item) }}</text>
        <view class="v2-feed__card-stats">
          <text>浏览 {{ item.stats?.viewCount ?? 0 }}</text>
          <text>评论 {{ item.stats?.commentCount ?? 0 }}</text>
          <text>点赞 {{ item.stats?.reactionCount ?? 0 }}</text>
          <text class="v2-feed__time">{{ formatDateTime(item.createdAt) }}</text>
        </view>
      </view>

      <view v-if="loadingMore" class="v2-feed__more">加载中…</view>
      <view v-else-if="moreError" class="v2-feed__more v2-feed__more--error">
        <text>{{ moreError }}</text>
        <button class="v2-feed__retry-small" @tap="loadMore">重试</button>
      </view>
      <view v-else-if="!exhausted" class="v2-feed__more" @tap="loadMore">加载更多</view>
      <view v-else class="v2-feed__more v2-feed__more--end">没有更多了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：首页瀑布流（/api/v2/feed）。
 * - 三个 Tab 与契约枚举一一对应（RECOMMEND/FOLLOWING/SCHOOL）；学校园隔离由令牌决定，页面不下发租户字段。
 * - 游标分页走 client 的 pager 封装，页面不自拼 cursor；触底/按钮双入口加载下一页。
 * - accessGranted=false 表示命中访问策略占位：正文位置渲染认证引导，不渲染受保护内容。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { feedPager, type Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { errorTextOf, formatDateTime, STUDENT_VERIFY_GUIDE_TEXT, type PagePhase } from '../shared/page-utils'

const TABS = [
  { key: 'RECOMMEND', label: '推荐' },
  { key: 'FOLLOWING', label: '关注' },
  { key: 'SCHOOL', label: '本校' },
] as const

type TabKey = (typeof TABS)[number]['key']

const state = ref<PagePhase>('loading')
const errorText = ref('')
const activeTab = ref<TabKey>('RECOMMEND')
const items = ref<Content[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)

let pager: CursorPager<Content> | null = null
// 代际令牌：Tab 切换/刷新会使在飞的 load/loadMore 结果过期——
// 慢网下旧 Tab 的响应晚于新 Tab 返回时，绝不允许它覆盖或追加进新列表
let loadGeneration = 0

function bodyOf(item: Content): string {
  if (item.accessGranted === false) return STUDENT_VERIFY_GUIDE_TEXT
  return item.excerpt || item.body || ''
}

function openDetail(contentId: string): void {
  if (!contentId) return
  Taro.navigateTo({ url: `/v2/pages/content-detail/index?id=${contentId}` })
}

function buildPager(tab: TabKey): CursorPager<Content> {
  return feedPager({ tab, limit: 10 })
}

async function load(): Promise<void> {
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  exhausted.value = false
  pager = buildPager(activeTab.value)
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    items.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (generation !== loadGeneration) return
    errorText.value = errorTextOf(cause, '内容加载失败')
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    if (!page) {
      exhausted.value = true
      return
    }
    items.value = [...items.value, ...page.items]
    exhausted.value = !page.hasMore
  } catch (cause) {
    if (generation !== loadGeneration) return
    moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function switchTab(tab: TabKey): void {
  if (tab === activeTab.value) return
  activeTab.value = tab
  void load()
}

useReachBottom(() => {
  void loadMore()
})

defineExpose({
  state,
  errorText,
  activeTab,
  items,
  loadingMore,
  moreError,
  exhausted,
  load,
  loadMore,
  switchTab,
  bodyOf,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-feed {
  min-height: 100vh;
  background: #f5f6fa;

  &__tabs {
    display: flex;
    background: #fff;
    position: sticky;
    top: 0;
    z-index: 1;
  }
  &__tab {
    flex: 1;
    text-align: center;
    padding: 24rpx 0;
    font-size: 28rpx;
    color: #4e5969;
    border-bottom: 4rpx solid transparent;
    &--active {
      color: #4f46e5;
      border-bottom-color: #4f46e5;
      font-weight: 600;
    }
  }
  &__phase { padding: 160rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__list { padding: 24rpx; display: flex; flex-direction: column; gap: 20rpx; }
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
    align-items: center;
    gap: 16rpx;
    font-size: 24rpx;
    color: #86909c;
  }
  &__board { color: #4f46e5; }
  &__author { color: #4e5969; }
  &__badge {
    color: #4f46e5;
    border: 2rpx solid #4f46e5;
    border-radius: 8rpx;
    padding: 0 8rpx;
    font-size: 20rpx;
    margin-left: 8rpx;
  }
  &__title { font-size: 30rpx; font-weight: 600; color: #1d2129; }
  &__body {
    font-size: 26rpx;
    color: #4e5969;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 3;
    overflow: hidden;
  }
  &__card-stats {
    display: flex;
    gap: 24rpx;
    font-size: 22rpx;
    color: #86909c;
  }
  &__time { margin-left: auto; }
  &__more {
    text-align: center;
    color: #86909c;
    font-size: 24rpx;
    padding: 24rpx 0 48rpx;
    &--error { color: #d03050; }
    &--end { color: #c9cdd4; }
  }
  &__retry { margin: 16rpx 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
  &__retry-small {
    display: inline-block;
    margin-top: 8rpx;
    font-size: 24rpx;
    background: transparent;
    color: #4f46e5;
    padding: 0 16rpx;
  }
}
</style>
