<template>
  <view class="activity-list-page">
    <CustomNavBar :title="t('活动中心')" show-back />

    <!-- 筛选Tab -->
    <view class="activity-list-page__tabs">
      <text
        v-for="tab in tabs"
        :key="tab.value"
        :class="['activity-list-page__tab', { 'activity-list-page__tab--active': currentTab === tab.value }]"
        class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab(tab.value)">{{ tab.label }}</text>
    </view>

    <!-- 活动列表 -->
    <view v-if="loading && activityList.length === 0" class="activity-list-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!loading && activityList.length === 0" class="activity-list-page__empty">
      <view class="medal medal--success"><view class="fi fi--xl fi-party" /></view>
      <text class="activity-list-page__empty-text">{{ t('暂无活动') }}</text>
    </view>

    <scroll-view v-else scroll-y class="activity-list-page__list" @scrolltolower="loadMore">
      <view
        v-for="item in activityList"
        :key="item.id"
        class="activity-list-page__card t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
        <image
          v-if="item.image"
          class="activity-list-page__card-img"
          :src="item.image"
          mode="aspectFill"
        />
        <view class="activity-list-page__card-info">
          <text class="activity-list-page__card-title">{{ item.content || item.title || t('活动') }}</text>
          <view class="activity-list-page__card-meta">
            <text v-if="item.deposit" class="activity-list-page__card-deposit">¥{{ item.deposit }}</text>
            <text class="activity-list-page__card-quota">{{ item.currentCount || 0 }}/{{ item.quota || 0 }}人</text>
          </view>
          <view class="activity-list-page__card-footer">
            <text class="activity-list-page__card-deadline">截止: {{ formatDate(item.deadline) }}</text>
            <view class="activity-list-page__card-footer-right">
              <!-- V5-R2-F2: 组织者视角 — 本人创建的活动在卡片上直接提供核销入口（无需先报名） -->
              <text
                v-if="isOwnerOf(item)"
                class="activity-list-page__card-verify t-press"
                hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="goVerify(item.id)">{{ t('核销签到') }}</text>
              <text
                class="activity-list-page__card-state"
                :class="`activity-list-page__card-state--${item.state}`"
              >{{ stateMap[item.state] || t('未知') }}</text>
            </view>
          </view>
        </view>
      </view>
      <view v-if="!hasMore" class="activity-list-page__end"><text>{{ t('没有更多了~') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { activityApi, isActivitySignupOpen, type SignUpActivity } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const activityList = ref<SignUpActivity[]>([])
const currentTab = ref('all')
const page = ref(1)
const hasMore = ref(true)

const tabs = [
  { label: t('全部'), value: 'all' },
  { label: t('报名中'), value: 'open' },
  { label: t('已结束'), value: 'closed' },
]

const stateMap: Record<number, string> = {
  0: t('报名中'),
  1: t('已结束'),
  2: t('已取消'),
  3: t('已结束'),
}

useLoad(async () => {
  await loadData()
})

const loadData = async (isLoadMore = false) => {
  if (!isLoadMore) {
    page.value = 1
    loading.value = true
    hasMore.value = true
  }
  try {
    // BUG-34修复: 后端 getActivityList 对 state<0 强制按 state=0（报名中）查询，
    // "全部"tab 不传 state 也只会拿到报名中的活动。改为并行请求 state=0/1/2 后合并
    // （"全部"下按截止/状态混排；后端如支持 state=-1 不过滤可后续替换，待主控处理）。
    if (currentTab.value === 'all') {
      const pages = await Promise.all([0, 1, 2].map((state) =>
        activityApi.list({ page: page.value, pageSize: 10, state, schoolId: auth.schoolId || 0 })
          .catch(() => ({ list: [] as SignUpActivity[], total: 0 })),
      ))
      const merged = pages.flatMap((r) => r?.list || [])
      // 去重（同一活动只会命中一个 state，防御性去重）
      const seen = new Set<string>()
      const list = merged.filter((item) => {
        if (seen.has(String(item.id))) return false
        seen.add(String(item.id))
        return true
      })
      activityList.value = isLoadMore ? [...activityList.value, ...list] : list
      // 三个并行子查询各取 pageSize 条，视为还有更多时保守关闭分页（全量场景数据量小）
      hasMore.value = false
      return
    }

    const params: Record<string, string | number | boolean | undefined> = {
      page: page.value,
      pageSize: 10,
      schoolId: auth.schoolId || 0,
    }
    if (currentTab.value === 'open') {
      params.state = 0
    } else if (currentTab.value === 'closed') {
      params.state = 1
    }
    const res = await activityApi.list(params)
    const list = (res?.list || []).filter((item) =>
      currentTab.value !== 'closed' || !isActivitySignupOpen(item.state),
    )
    if (isLoadMore) {
      activityList.value = [...activityList.value, ...list]
    } else {
      activityList.value = list
    }
    hasMore.value = list.length >= 10
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const switchTab = (tab: string) => {
  if (currentTab.value === tab) return
  currentTab.value = tab
  loadData()
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadData(true)
  }
}

const formatDate = (dateStr: string) => {
  if (!dateStr) return '无截止时间'
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const d = new Date(dateStr.replace(' ', 'T'))
  return `${d.getMonth() + 1}月${d.getDate()}日`
}

const goDetail = (activityId: string) => {
  Taro.navigateTo({ url: `/package_misc/pages/sign-up/index?activityId=${activityId}` })
}

// V5-R2-F2: 组织者判定 — 列表数据带 ownerId（后端 SignUpActivity 透出），纯展示入口，
// 权限仍由核销页/服务端 verify 端点的 ownerId 判权兜底
const isOwnerOf = (item: SignUpActivity): boolean => {
  const uid = auth.user?.id
  return Boolean(item?.ownerId && uid && String(item.ownerId) === String(uid))
}

const goVerify = (activityId: string) => {
  Taro.navigateTo({ url: `/package_misc/pages/activity-verify/index?activityId=${activityId}` })
}

// 分享卡片：列表为落地页（无单活动参数，useLoad 无需接参），固定推广文案不依赖列表数据（空列表文案不变）
useShareAppMessage(() => ({
  title: t('🎉 肥哥校园活动中心，报名组队一起玩'),
  path: '/package_misc/pages/activity-list/index',
}))
useShareTimeline(() => ({
  title: t('🎉 肥哥校园活动中心，报名组队一起玩'),
}))
</script>

<style lang="scss">
.activity-list-page {
  min-height: 100vh; background: var(--bg-primary);
  &__tabs { display: flex; padding: 16rpx 24rpx; gap: 32rpx; background: var(--bg-card); }
  &__tab { font-size: var(--fs-28); color: var(--text-tertiary); padding: 8rpx 0; position: relative; }
  &__tab--active { color: var(--accent); font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 40rpx; height: 4rpx; background: var(--accent); border-radius: 2rpx; } }
  &__list { height: calc(100vh - 180rpx); padding: 16rpx; }
  &__card { background: var(--bg-card); border-radius: 16rpx; overflow: hidden; margin-bottom: 16rpx; }
  &__card-img { width: 100%; height: 240rpx; }
  &__card-info { padding: 24rpx; }
  &__card-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 12rpx; }
  &__card-meta { display: flex; gap: 24rpx; margin-bottom: 8rpx; }
  &__card-deposit { font-size: var(--fs-28); color: var(--price); font-weight: 600; }
  &__card-quota { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__card-footer { display: flex; justify-content: space-between; align-items: center; }
  &__card-footer-right { display: flex; align-items: center; gap: 12rpx; }
  &__card-verify { font-size: var(--fs-22); padding: 4rpx 16rpx; border-radius: 16rpx; background: var(--accent-bg); color: var(--accent); font-weight: 600; }
  &__card-deadline { font-size: var(--fs-22); color: var(--text-disabled); }
  &__card-state { font-size: var(--fs-22); padding: 4rpx 16rpx; border-radius: 16rpx; background: var(--border-light); color: var(--text-tertiary); }
  &__card-state--1 { background: var(--success-bg); color: var(--success); }
  &__card-state--3 { background: var(--danger-bg); color: var(--danger); }
  &__loading, &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__end { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
}
</style>
