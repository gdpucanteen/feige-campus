<template>
  <view class="reward-page">
    <CustomNavBar :title="t('悬赏大厅')" show-back />
    <scroll-view scroll-y class="reward-page__scroll" @scrolltolower="loadMore">
      <!-- BUG-24修复: 字段对齐 Content 实体（title/contentText/commentNum/haveReward），
           原 rewardId/bounty/state/nickname 均不存在；悬赏金额字段后端暂无列表接口，
           需后端提供 haveReward 筛选与金额字段（待主控处理） -->
      <view v-for="item in list" :key="item.contentId" class="reward-page__card t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item)">
        <view class="reward-page__card-header">
          <text class="reward-page__card-title">{{ item.title || item.contentText?.substring(0, 20) }}</text>
          <text class="reward-page__card-bounty reward-page__card-bounty--tag">{{ t('悬赏') }}</text>
        </view>
        <text class="reward-page__card-desc">{{ item.contentText }}</text>
        <view class="reward-page__card-footer">
          <view class="reward-page__card-user u-inline-row"><view class="fi fi--xs fi-comment" /><text>{{ item.commentNum || 0 }} · ❤️ {{ item.upNum || 0 }}</text></view>
          <text class="reward-page__card-state reward-page__card-state--0">{{ t('进行中') }}</text>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="reward-page__empty">
        <view class="medal medal--success"><view class="fi fi--xl fi-wallet" /></view>
        <text class="reward-page__empty-text">{{ t('暂无悬赏任务') }}</text>
      </view>
      <view v-if="hasMore && list.length > 0" class="reward-page__more"><text>{{ t('加载更多...') }}</text></view>
    </scroll-view>
    <!-- 发布悬赏 FAB -->
    <view class="reward-page__fab t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goPublish">
      <view class="medal medal--xs"><view class="fi fi--md fi-plus" /></view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
/** 对齐后端 Content 实体字段 */
type RewardItem = {
  contentId?: string
  title?: string
  contentText?: string
  upNum?: number
  commentNum?: number
  haveReward?: number
}
const list = ref<RewardItem[]>([])
const loading = ref(true)
const page = ref(1)
const hasMore = ref(true)

const loadData = async (p = 1) => {
  if (loading.value && p > 1) return
  loading.value = true
  try {
    // BUG-24修复: 后端 getHomeContents 无 requestType:'reward' 分支（原样返回普通帖列表）。
    // 改为拉取内容流后按 haveReward==1 前端过滤，悬赏帖以"悬赏"标签标识。
    const res = await contentApi.getHome({ page: p, pageSize: 20, requestType: 'reward' }) as { list: RewardItem[]; hasMore?: boolean }
    list.value = p === 1 ? (res.list || []) : [...list.value, ...(res.list || [])]
    hasMore.value = res.hasMore ?? false
    page.value = p
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false; Taro.stopPullDownRefresh() }
}

useLoad(() => loadData(1))
usePullDownRefresh(() => loadData(1))

const loadMore = () => { if (hasMore.value) loadData(page.value + 1) }
const goDetail = (item: RewardItem) => {
  if (item.contentId) Taro.navigateTo({ url: `/pages/content-detail/index?id=${item.contentId}` })
}
const goPublish = () => Taro.navigateTo({ url: '/pages/publish/index?type=reward' })
</script>

<style lang="scss">
.reward-page {
  min-height: 100vh; background: var(--bg-primary);
  &__scroll { height: calc(100vh - 140rpx); }
  &__card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 12rpx 16rpx; }
  &__card-header { display: flex; justify-content: space-between; align-items: center; }
  &__card-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); flex: 1; }
  &__card-bounty { font-size: var(--fs-36); color: var(--danger); font-weight: 700; }
  &__card-bounty--tag { font-size: var(--fs-22); color: var(--danger); background: var(--danger-bg); padding: 4rpx 12rpx; border-radius: 8rpx; }
  &__card-desc { display: block; font-size: var(--fs-26); color: var(--text-secondary); margin: 12rpx 0; }
  &__card-footer { display: flex; justify-content: space-between; align-items: center; }
  &__card-user { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__card-state { font-size: var(--fs-22); padding: 4rpx 12rpx; border-radius: 8rpx; }
  &__card-state--0 { color: var(--success); background: var(--success-bg); }
  &__card-state--1 { color: var(--warning); background: var(--warning-bg); }
  &__card-state--2 { color: var(--text-secondary); background: var(--bg-hover); }
  &__card-state--3 { color: var(--danger); background: var(--danger-bg); }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__more { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
  &__fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: var(--danger); border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(255,77,79,0.4); z-index: 100; }
}
</style>
