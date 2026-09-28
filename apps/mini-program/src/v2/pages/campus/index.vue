<template>
  <view class="v2-campus">
    <view class="v2-campus__tabs">
      <view
        v-for="tab in TABS"
        :key="tab.key"
        class="v2-campus__tab"
        :class="{ 'v2-campus__tab--active': activeTab === tab.key }"
        @tap="switchTab(tab.key)"
      >
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <view v-if="state === 'loading'" class="v2-campus__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-campus__phase v2-campus__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-campus__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-campus__body">
      <view v-if="state === 'empty'" class="v2-campus__phase">{{ EMPTY_TEXT[activeTab] }}</view>

      <!-- 公告：标题 + 正文 + 发布时间；publishedAt 缺失时如实回退创建时间并标注（契约事实见脚本注释） -->
      <view v-else-if="activeTab === 'announcements'" class="v2-campus__list">
        <view v-for="item in announcements" :key="item.id" class="v2-campus__card">
          <text class="v2-campus__card-title">{{ item.title }}</text>
          <text v-if="item.body" class="v2-campus__card-text">{{ item.body }}</text>
          <text class="v2-campus__card-meta">{{ announcementTimeOf(item) }}</text>
        </view>
      </view>

      <!-- 活动：字段按 schema UserActivity 有什么渲染什么（无 location/signedUpCount，那是管理端形状） -->
      <view v-else-if="activeTab === 'activities'" class="v2-campus__list">
        <view v-for="item in activities" :key="item.id" class="v2-campus__card">
          <view class="v2-campus__card-head">
            <text class="v2-campus__card-title">{{ item.title }}</text>
            <text class="v2-campus__badge">{{ activityStateLabel(item.state) }}</text>
          </view>
          <text v-if="item.description" class="v2-campus__card-text">{{ item.description }}</text>
          <text class="v2-campus__card-meta">活动时间：{{ activityTimeOf(item) }}</text>
          <view class="v2-campus__card-foot">
            <text v-if="activityPriceOf(item)" class="v2-campus__price">{{ activityPriceOf(item) }}</text>
            <text v-if="item.capacity !== undefined" class="v2-campus__quota">名额 {{ item.capacity }}</text>
          </view>
        </view>
      </view>

      <!-- 板块：契约注明 description 在 board 表没有列、响应当前不携带；字段 optional，渲染不到就空着 -->
      <view v-else class="v2-campus__list">
        <view v-for="item in boards" :key="item.id" class="v2-campus__card">
          <view class="v2-campus__card-head">
            <text class="v2-campus__card-title">{{ item.name }}</text>
            <text v-if="item.requiresVerification" class="v2-campus__badge">需学生认证</text>
          </view>
          <text v-if="item.slug" class="v2-campus__card-meta"># {{ item.slug }}</text>
          <text v-if="item.description" class="v2-campus__card-text">{{ item.description }}</text>
        </view>
      </view>

      <view v-if="loadingMore" class="v2-campus__more">正在加载更多…</view>
      <view v-else-if="moreError" class="v2-campus__more v2-campus__more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="!exhausted && state === 'success'" class="v2-campus__more" @tap="loadMore">加载更多</view>
      <view v-else-if="state === 'success'" class="v2-campus__more v2-campus__more--end">没有更多了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：校园公告 · 活动（板块）三 Tab 只读页。
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - GET /api/v2/announcements 只出 PUBLISHED 且在有效期内的公告（schoolId 由服务端从登录态解析，
 *    不接受请求参数）；UserAnnouncement.publishedAt 是可选字段——缺失时如实回退展示 createdAt 并标注。
 *  - GET /api/v2/activities 只出可见状态集合（OPEN/FULL/CLOSED/SETTLED），DRAFT/CANCELLED 不出用户侧；
 *    UserActivity 不带 location/signedUpCount（那是管理端 Activity 的形状），页面不渲染不存在的字段。
 *  - GET /api/v2/boards 只出 ACTIVE 板块；契约注明 description 在 board 表没有列、响应当前不携带。
 * 三个 Tab 复用同一套五态加载状态机，切换即重建游标（旧响应按 generation 丢弃，不覆盖新列表）。
 */
import { onMounted, ref } from 'vue'
import { useReachBottom } from '@tarojs/taro'
import {
  activitiesPager,
  announcementsPager,
  boardsPager,
  type Board,
  type UserActivity,
  type UserAnnouncement,
} from '../../services/api/campus'
import type { CursorPager } from '../../services/api/client'
import { errorTextOf, formatDateTime, formatMoney, type PagePhase } from '../shared/page-utils'

const TABS = [
  { key: 'announcements', label: '公告' },
  { key: 'activities', label: '活动' },
  { key: 'boards', label: '板块' },
] as const
type TabKey = (typeof TABS)[number]['key']

const PAGE_SIZE = 20
const EMPTY_TEXT: Record<TabKey, string> = {
  announcements: '本校暂无公告',
  activities: '暂无活动',
  boards: '暂无板块',
}

// 枚举来源：schema AdminActivityState（activity.state 建表值域）。用户侧契约不出 DRAFT/CANCELLED，
// 万一出现也按原文标签如实渲染，不做隐藏或伪装。
const ACTIVITY_STATE_LABELS: Record<UserActivity['state'], string> = {
  DRAFT: '草稿',
  OPEN: '报名中',
  FULL: '已满员',
  CLOSED: '已报名截止',
  CANCELLED: '已取消',
  SETTLED: '已结束',
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const activeTab = ref<TabKey>('announcements')
const announcements = ref<UserAnnouncement[]>([])
const activities = ref<UserActivity[]>([])
const boards = ref<Board[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)

let pager: CursorPager<UserAnnouncement> | CursorPager<UserActivity> | CursorPager<Board> | null = null
let loadGeneration = 0

function createPager(tab: TabKey): CursorPager<UserAnnouncement> | CursorPager<UserActivity> | CursorPager<Board> {
  if (tab === 'activities') return activitiesPager({ limit: PAGE_SIZE })
  if (tab === 'boards') return boardsPager({ limit: PAGE_SIZE })
  return announcementsPager({ limit: PAGE_SIZE })
}

function applyPage(items: UserAnnouncement[] | UserActivity[] | Board[], append: boolean): void {
  if (activeTab.value === 'activities') {
    activities.value = append ? [...activities.value, ...(items as UserActivity[])] : (items as UserActivity[])
  } else if (activeTab.value === 'boards') {
    boards.value = append ? [...boards.value, ...(items as Board[])] : (items as Board[])
  } else {
    announcements.value = append ? [...announcements.value, ...(items as UserAnnouncement[])] : (items as UserAnnouncement[])
  }
}

// 公告时间：publishedAt 是可选字段（契约：没发布过时刻就没有这格），缺失时如实显示创建时间并标注
function announcementTimeOf(item: UserAnnouncement): string {
  return item.publishedAt
    ? `发布于 ${formatDateTime(item.publishedAt)}`
    : `创建于 ${formatDateTime(item.createdAt)}（无发布时间）`
}

function activityStateLabel(activityState: UserActivity['state']): string {
  return ACTIVITY_STATE_LABELS[activityState] ?? activityState
}

function activityTimeOf(item: UserActivity): string {
  return `${formatDateTime(item.startsAt)} ~ ${formatDateTime(item.endsAt)}`
}

// 契约：ticketAmountMinor 缺省不渲染；0 表示免费；金额一律走整数分格式化
function activityPriceOf(item: UserActivity): string {
  if (item.ticketAmountMinor === undefined) return ''
  if (item.ticketAmountMinor === 0) return '免费'
  return formatMoney(item.ticketAmountMinor, item.currency ?? 'CNY')
}

async function load(): Promise<void> {
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  exhausted.value = false
  pager = createPager(activeTab.value)
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    applyPage(page?.items ?? [], false)
    exhausted.value = !page?.hasMore
    state.value = (page?.items.length ?? 0) > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    errorText.value = errorTextOf(cause, '校园信息加载失败')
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
    if (generation !== loadGeneration || !page) return
    applyPage(page.items, true)
    exhausted.value = !page.hasMore
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function switchTab(tab: TabKey): void {
  if (tab === activeTab.value) return
  activeTab.value = tab
  void load()
}

useReachBottom(() => void loadMore())

defineExpose({
  state,
  errorText,
  activeTab,
  announcements,
  activities,
  boards,
  exhausted,
  loadingMore,
  moreError,
  load,
  loadMore,
  switchTab,
  announcementTimeOf,
  activityStateLabel,
  activityTimeOf,
  activityPriceOf,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-campus {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__tabs { display: flex; gap: 32rpx; margin-bottom: 24rpx; }
  &__tab {
    padding-bottom: 14rpx; color: #8f959e; font-size: 28rpx; font-weight: 600;
    border-bottom: 4rpx solid transparent;
    &--active { color: #4f46e5; border-bottom-color: #4f46e5; }
  }
  &__phase {
    padding: 120rpx 0; text-align: center; color: #666; font-size: 26rpx;
    display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; }
  }
  &__body { display: flex; flex-direction: column; gap: 16rpx; }
  &__list { display: flex; flex-direction: column; gap: 16rpx; }
  &__card {
    background: #fff; border-radius: 16rpx; padding: 28rpx 32rpx;
    display: flex; flex-direction: column; gap: 12rpx;
  }
  &__card-head { display: flex; align-items: center; gap: 12rpx; }
  &__card-title { flex: 1; min-width: 0; font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__badge {
    flex-shrink: 0; font-size: 20rpx; color: #4f46e5; background: #eef0ff;
    padding: 2rpx 12rpx; border-radius: 14rpx;
  }
  &__card-text { font-size: 26rpx; color: #4e5969; line-height: 1.55; }
  &__card-meta { font-size: 22rpx; color: #8f959e; }
  &__card-foot { display: flex; align-items: center; gap: 20rpx; }
  &__price { font-size: 26rpx; color: #d03050; font-weight: 600; }
  &__quota { font-size: 22rpx; color: #8f959e; }
  &__more { padding: 24rpx 0; text-align: center; color: #8f959e; font-size: 24rpx;
    &--error { color: #d03050; }
    &--end { color: #c9cdd4; }
  }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
