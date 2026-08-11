<template>
  <view class="reward-page">
    <CustomNavBar :title="t('悬赏大厅')" show-back />
    <scroll-view scroll-y class="reward-page__scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.rewardId" class="reward-page__card" @tap="goDetail(item)">
        <view class="reward-page__card-header">
          <text class="reward-page__card-title">{{ item.title }}</text>
          <text class="reward-page__card-bounty">¥{{ item.bounty }}</text>
        </view>
        <text class="reward-page__card-desc">{{ item.description }}</text>
        <view class="reward-page__card-footer">
          <text class="reward-page__card-user">{{ t('发布者') }}: {{ item.nickname || t('匿名') }}</text>
          <text class="reward-page__card-state" :class="`reward-page__card-state--${item.state}`">
            {{ stateText(item.state) }}
          </text>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="reward-page__empty">
        <text style="font-size: 80rpx">💰</text>
        <text class="reward-page__empty-text">{{ t('暂无悬赏任务') }}</text>
      </view>
      <view v-if="hasMore && list.length > 0" class="reward-page__more"><text>{{ t('加载更多...') }}</text></view>
    </scroll-view>
    <!-- 发布悬赏 FAB -->
    <view class="reward-page__fab" @tap="goPublish">
      <text style="font-size: 48rpx">➕</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
type RewardItem = {
  rewardId?: string | number
  contentId?: string | number
  title?: string
  bounty?: number | string
  description?: string
  nickname?: string
  state?: number
}
const list = ref<RewardItem[]>([])
const loading = ref(true)
const page = ref(1)
const hasMore = ref(true)

const loadData = async (p = 1) => {
  if (loading.value && p > 1) return
  loading.value = true
  try {
    // 悬赏列表通过 contentApi 获取带悬赏标签的内容
    // 这里使用 rewardApi.getByContent 获取单个悬赏详情
    // 列表接口暂时通过通用接口获取
    const res = await contentApi.getHome({ page: p, pageSize: 10, schoolId: auth.schoolId, requestType: 'reward' }) as { list: RewardItem[]; hasMore?: boolean }
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore ?? false
    page.value = p
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false; Taro.stopPullDownRefresh() }
}

useLoad(() => loadData(1))
usePullDownRefresh(() => loadData(1))

const loadMore = () => { if (hasMore.value) loadData(page.value + 1) }
const stateText = (s: number | undefined) => ({ 0: t('进行中'), 1: t('已认领'), 2: t('已完成'), 3: t('已取消') } as Record<number, string>)[s ?? -1] || t('未知')
const goDetail = (item: RewardItem) => {
  if (item.contentId) Taro.navigateTo({ url: `/pages/content-detail/index?id=${item.contentId}` })
}
const goPublish = () => Taro.navigateTo({ url: '/pages/publish/index?type=reward' })
</script>

<style lang="scss">
.reward-page {
  min-height: 100vh; background: #f5f5f5;
  &__scroll { height: calc(100vh - 140rpx); }
  &__card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 12rpx 16rpx; }
  &__card-header { display: flex; justify-content: space-between; align-items: center; }
  &__card-title { font-size: 30rpx; font-weight: 600; color: #333; flex: 1; }
  &__card-bounty { font-size: 36rpx; color: #ff4d4f; font-weight: 700; }
  &__card-desc { display: block; font-size: 26rpx; color: #666; margin: 12rpx 0; }
  &__card-footer { display: flex; justify-content: space-between; align-items: center; }
  &__card-user { font-size: 22rpx; color: #999; }
  &__card-state { font-size: 22rpx; padding: 4rpx 12rpx; border-radius: 8rpx; }
  &__card-state--0 { color: #10b981; background: #d1fae5; }
  &__card-state--1 { color: #f59e0b; background: #fef3c7; }
  &__card-state--2 { color: #6b7280; background: #f3f4f6; }
  &__card-state--3 { color: #ef4444; background: #fee2e2; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__more { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
  &__fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: #ff4d4f; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(255,77,79,0.4); z-index: 100; }
}
</style>
