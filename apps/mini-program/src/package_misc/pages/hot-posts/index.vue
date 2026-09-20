<template>
  <view class="hot-posts-page">
    <CustomNavBar :title="t('热榜')" show-back />

    <!-- Tab栏 -->
    <view class="hot-posts-page__tabs">
      <view
        v-for="(tab, i) in tabs"
        :key="i"
        class="hot-posts-page__tab t-press"
        :class="{ active: currentTab === i }"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab(i)">{{ tab.name }}</view>
    </view>

    <!-- 帖子列表 -->
    <scroll-view scroll-y class="hot-posts-page__list" @scrolltolower="loadMore">
      <view class="hot-posts-page__list-inner">
        <view v-if="loading && list.length === 0" class="hot-posts-page__loading">{{ t('加载中...') }}</view>
        <view v-if="!loading && list.length === 0" class="hot-posts-page__empty">{{ t('暂无热帖') }}</view>

        <view
          v-for="(item, index) in list"
          :key="index"
          class="hot-posts-page__item t-press"
          hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item)">
          <view class="hot-posts-page__rank" :class="{ top: index < 3 }">{{ index + 1 }}</view>
          <view class="hot-posts-page__item-body">
            <view class="hot-posts-page__item-header">
              <view class="hot-posts-page__item-text">
                <text v-if="item.title" class="hot-posts-page__item-title">{{ item.title }}</text>
                <text class="hot-posts-page__item-content">{{ item.contentText }}</text>
              </view>
              <image
                v-if="item.contentUrls && item.contentUrls.length > 0"
                class="hot-posts-page__item-img"
                :src="ossImage(item.contentUrls[0], 300)"
                mode="aspectFill"
              />
            </view>
            <view class="hot-posts-page__item-footer">
              <view class="hot-posts-page__item-tag">#{{ item.contentTypeLabel || t('帖子') }}</view>
              <view class="hot-posts-page__item-stats">
                <text class="hot-posts-page__item-hot">{{ computeHot(item) }}热度</text>
                <text class="hot-posts-page__item-comment">{{ item.commentNum || 0 }} 评论</text>
                <text class="hot-posts-page__item-like">{{ item.upNum || 0 }} 点赞</text>
              </view>
            </view>
          </view>
        </view>

        <view v-if="loading && list.length > 0" class="hot-posts-page__more">加载更多...</view>
        <view v-if="!loading && !hasMore && list.length > 0" class="hot-posts-page__end">{{ t('没有更多了') }}</view>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ossImage } from '@/utils/ossImage'
import { ref } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { commonApi, contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(false)
const hasMore = ref(true)
const currentTab = ref(0)
const page = ref(1)
type PostItem = {
  id?: string | number
  contentId?: string | number
  title?: string
  contentText?: string
  contentUrls?: string[]
  contentTypeLabel?: string
  commentNum?: number
  upNum?: number
  realReadNum?: number
}
const list = ref<PostItem[]>([])

// BUG-25: "今日榜"维度后端不存在（commonApi.hotContents 与全站榜同数据），移除误导性 tab；
// 后端如需按日榜单需另行提供（待主控处理）
const tabs = [
  { name: t('本校热榜'), type: 'school' },
  { name: t('全站热榜'), type: 'global' },
]

const switchTab = (i: number) => {
  if (currentTab.value === i) return
  currentTab.value = i
  page.value = 1
  hasMore.value = true
  list.value = []
  loadData()
}

const loadData = async () => {
  if (loading.value) return
  loading.value = true
  try {
    const tab = tabs[currentTab.value]
    if (tab.type === 'global' || tab.type === 'daily') {
      // 全站/今日热榜使用 commonApi
      const res = await commonApi.hotContents(auth.schoolId) as PostItem[] | { list?: PostItem[] }
      const items = Array.isArray(res) ? res : (res?.list || [])
      if (page.value === 1) {
        list.value = items
      } else {
        list.value.push(...items)
      }
      hasMore.value = false // commonApi 不分页
    } else {
      // BUG-25修复: 后端 getHomeContents 没有 sort 参数（被丢弃，实际按时间倒序返回），
      // 热榜必须传 requestType:'hot' 走后端热榜缓存与排序分支
      const res = await contentApi.getHome({
        page: page.value,
        pageSize: 20,
        requestType: 'hot',
      }) as { list?: PostItem[]; hasMore?: boolean }
      const items = res?.list || []
      if (page.value === 1) {
        list.value = items
      } else {
        list.value.push(...items)
      }
      hasMore.value = res?.hasMore || false
    }
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const loadMore = () => {
  if (!hasMore.value || loading.value) return
  page.value++
  loadData()
}

const computeHot = (item: PostItem) => {
  return (item.commentNum || 0) * 5 + (item.upNum || 0) * 5 + (item.realReadNum || 0) * 5
}

const goDetail = (item: PostItem) => {
  Taro.navigateTo({ url: `/pages/content-detail/index?id=${item.contentId || item.id}` })
}

// 初始加载
useLoad(() => loadData())

// v8-r3 C 表 P1: 分享 — 热榜卡片（标题带当前榜单 scope + 榜首摘要；落地页即本页，无需参数）
const buildHotShareTitle = (): string => {
  const scope = currentTab.value === 1 ? t('全站') : t('本校')
  const top = list.value[0]
  const head = (top?.title || top?.contentText || '').trim()
  const digest = head ? (head.length > 18 ? `${head.slice(0, 18)}…` : head) : ''
  return digest ? `🔥 ${scope}热榜第1：${digest}` : `🔥 ${scope}热榜来了，看看大家在聊什么`
}

useShareAppMessage(() => ({
  title: buildHotShareTitle(),
  path: '/package_misc/pages/hot-posts/index',
}))
useShareTimeline(() => ({
  title: buildHotShareTitle(),
  query: '',
}))
</script>

<style lang="scss">
.hot-posts-page {
  min-height: 100vh; background: var(--bg-primary); display: flex; flex-direction: column;

  &__tabs { display: flex; background: var(--bg-card); padding: 0 16rpx; border-bottom: 1rpx solid var(--border-light); }
  &__tab { flex: 1; text-align: center; padding: 24rpx 0; font-size: var(--fs-28); color: var(--text-secondary); position: relative; }
  &__tab.active { color: var(--accent); font-weight: 600; }
  &__tab.active::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 6rpx; background: var(--accent); border-radius: 3rpx; }

  &__list { flex: 1; }
  &__list-inner { padding: 16rpx; }
  &__loading, &__empty { text-align: center; padding: 80rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__more, &__end { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }

  &__item { display: flex; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
  &__rank { width: 60rpx; font-size: var(--fs-36); font-weight: 700; color: var(--text-tertiary); flex-shrink: 0; }
  &__rank.top { color: var(--danger); }
  &__item-body { flex: 1; min-width: 0; }
  &__item-header { display: flex; justify-content: space-between; }
  &__item-text { flex: 1; min-width: 0; }
  &__item-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 8rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__item-content { font-size: var(--fs-26); color: var(--text-secondary); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
  &__item-img { width: 180rpx; height: 120rpx; border-radius: 12rpx; margin-left: 16rpx; flex-shrink: 0; }
  &__item-footer { display: flex; justify-content: space-between; align-items: center; margin-top: 16rpx; }
  &__item-tag { background: var(--success-bg); color: var(--success); font-size: var(--fs-22); padding: 6rpx 16rpx; border-radius: 6rpx; }
  &__item-stats { display: flex; gap: 16rpx; }
  &__item-hot { color: var(--danger-light); font-weight: 600; font-size: var(--fs-24); }
  &__item-comment, &__item-like { color: #bababa; font-size: var(--fs-24); }
}
</style>
