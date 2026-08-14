<template>
  <view class="cross-square-page">
    <CustomNavBar :title="t('跨校广场')" show-back />
    <!-- 学校切换 -->
    <view class="cross-square-page__school-bar" @tap="goSchoolList">
      <text class="cross-square-page__school-name">🏫 {{ currentSchoolName }}</text>
      <text class="cross-square-page__switch">{{ t('切换学校') }} ›</text>
    </view>
    <!-- 帖子列表 -->
    <scroll-view v-if="contents.length > 0" scroll-y class="cross-square-page__scroll" @scrolltolower="loadMore">
      <view v-for="item in contents" :key="item.contentId" class="cross-square-page__card"
        @tap="goDetail(item.contentId)">
        <view class="cross-square-page__card-header">
          <text class="cross-square-page__card-user">{{ item.nickname || t('匿名') }}</text>
          <text class="cross-square-page__card-school">🏫 {{ item.schoolName || t('未知学校') }}</text>
        </view>
        <text class="cross-square-page__card-title">{{ item.title }}</text>
        <text class="cross-square-page__card-content">{{ item.content ? item.content.substring(0, 80) + '...' : '' }}</text>
        <view class="cross-square-page__card-footer">
          <text class="cross-square-page__card-stat">❤️ {{ item.likeCount || 0 }}</text>
          <text class="cross-square-page__card-stat">💬 {{ item.commentCount || 0 }}</text>
          <text class="cross-square-page__card-time">{{ item.createTime }}</text>
        </view>
      </view>
      <view v-if="hasMore" class="cross-square-page__loading"><text>{{ t('加载中...') }}</text></view>
      <view v-else class="cross-square-page__end"><text>{{ t('没有更多了~') }}</text></view>
    </scroll-view>
    <view v-else-if="loading" class="cross-square-page__empty">
      <text style="font-size: 80rpx">⏳</text>
      <text class="cross-square-page__empty-text">{{ t('加载中...') }}</text>
    </view>
    <view v-else class="cross-square-page__empty">
      <text style="font-size: 80rpx">🌐</text>
      <text class="cross-square-page__empty-text">{{ t('该学校暂无内容') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

interface SquareContent {
  contentId: string
  nickname?: string
  schoolName?: string
  title: string
  content?: string
  likeCount?: number
  commentCount?: number
  createTime?: string
}

const { t } = useI18n()
const auth = useAuthStore()
const contents = ref<SquareContent[]>([])
const loading = ref(true)
const page = ref(1)
const hasMore = ref(true)
const currentSchoolId = ref(auth.schoolId)
const currentSchoolName = ref('我的学校')

// 监听学校切换事件
const onSchoolChanged = (data: { schoolId: number; schoolName: string }) => {
  currentSchoolId.value = data.schoolId
  currentSchoolName.value = data.schoolName
  loadData(1)
}
Taro.eventCenter.on('cross:schoolChanged', onSchoolChanged)

// 页面卸载时移除事件监听，防止内存泄漏和重复触发
onUnmounted(() => {
  Taro.eventCenter.off('cross:schoolChanged', onSchoolChanged)
})

const loadData = async (pageNum = 1) => {
  if (pageNum === 1) loading.value = true
  try {
    const res = await contentApi.getHome({ page: pageNum, pageSize: 10, schoolId: currentSchoolId.value, requestType: 'cross' })
    contents.value = pageNum === 1 ? res.list as unknown as SquareContent[] : [...contents.value, ...(res.list as unknown as SquareContent[])]
    hasMore.value = res.hasMore
    page.value = pageNum
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false; Taro.stopPullDownRefresh() }
}

useLoad(() => {
  // 修复: 初始化时加载当前学校名称
  loadSchoolName()
  loadData(1)
})
usePullDownRefresh(() => loadData(1))

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }
const goDetail = (contentId: string) => Taro.navigateTo({ url: `/package_cross/pages/detail/index?id=${contentId}` })

// 修复: 从学校列表加载当前学校名称
const loadSchoolName = async () => {
  try {
    const res = await contentApi.getSchools()
    const schools = (Array.isArray(res) ? res : []) as { schoolId?: number; schoolName?: string }[]
    const found = schools.find((s) => s.schoolId === currentSchoolId.value)
    if (found) currentSchoolName.value = found.schoolName || t('我的学校')
  } catch (e) { console.warn('加载跨校广场失败', e) }
}
const goSchoolList = () => Taro.navigateTo({ url: '/package_cross/pages/school-list/index' })
</script>

<style lang="scss">
.cross-square-page {
  min-height: 100vh; background: #f5f5f5;
  &__school-bar { display: flex; align-items: center; justify-content: space-between; padding: 20rpx 24rpx; background: #fff; border-bottom: 1rpx solid #eee; }
  &__school-name { font-size: 28rpx; font-weight: 600; color: #333; }
  &__switch { font-size: 24rpx; color: #4f46e5; }
  &__scroll { height: calc(100vh - 220rpx); }
  &__card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 12rpx 16rpx; }
  &__card-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12rpx; }
  &__card-user { font-size: 26rpx; color: #666; }
  &__card-school { font-size: 22rpx; color: #4f46e5; background: #eef2ff; padding: 4rpx 12rpx; border-radius: 8rpx; }
  &__card-title { display: block; font-size: 30rpx; font-weight: 600; color: #333; margin-bottom: 8rpx; }
  &__card-content { display: block; font-size: 26rpx; color: #999; line-height: 1.5; }
  &__card-footer { display: flex; gap: 24rpx; margin-top: 12rpx; }
  &__card-stat { font-size: 22rpx; color: #aaa; }
  &__card-time { font-size: 22rpx; color: #ccc; margin-left: auto; }
  &__loading, &__end { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
}
</style>
