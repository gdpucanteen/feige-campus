<template>
  <view class="cross-square-page">
    <CustomNavBar :title="t('跨校广场')" show-back />
    <!-- 学校切换 -->
    <view class="cross-square-page__school-bar t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goSchoolList">
      <view class="cross-square-page__school-name u-inline-row"><view class="fi fi--xs fi-cap" /><text>{{ currentSchoolName }}</text></view>
      <text class="cross-square-page__switch">{{ t('切换学校') }} ›</text>
    </view>
    <!-- 帖子列表 -->
    <scroll-view v-if="contents.length > 0" scroll-y class="cross-square-page__scroll" @scrolltolower="loadMore">
      <!-- 字段对齐 Content 实体（contentText/upNum/commentNum），无 nickname/schoolName 聚合 -->
      <view v-for="item in contents" :key="item.contentId" class="cross-square-page__card t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.contentId)">
        <view class="cross-square-page__card-header">
          <text class="cross-square-page__card-user">{{ t('匿名') }}</text>
          <view class="cross-square-page__card-school u-inline-row"><view class="fi fi--xs fi-cap" /><text>{{ currentSchoolName }}</text></view>
        </view>
        <text class="cross-square-page__card-title">{{ item.title }}</text>
        <text class="cross-square-page__card-content">{{ item.contentText ? item.contentText.substring(0, 80) + '...' : '' }}</text>
        <view class="cross-square-page__card-footer">
          <view class="cross-square-page__card-stat u-inline-row"><view class="fi fi--xs fi-heart" /><text>{{ item.upNum || 0 }}</text></view>
          <view class="cross-square-page__card-stat u-inline-row"><view class="fi fi--xs fi-comment" /><text>{{ item.commentNum || 0 }}</text></view>
          <text class="cross-square-page__card-time">{{ item.createTime }}</text>
        </view>
      </view>
      <view v-if="hasMore" class="cross-square-page__loading"><text>{{ t('加载中...') }}</text></view>
      <view v-else class="cross-square-page__end"><text>{{ t('没有更多了~') }}</text></view>
    </scroll-view>
    <view v-else-if="loading" class="cross-square-page__empty">
      <view class="medal medal--warning"><view class="fi fi--xl fi-hourglass" /></view>
      <text class="cross-square-page__empty-text">{{ t('加载中...') }}</text>
    </view>
    <view v-else class="cross-square-page__empty">
      <view class="medal medal--accent"><view class="fi fi--xl fi-globe" /></view>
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

/** 对齐后端 Content 实体字段 */
interface SquareContent {
  contentId: string
  title: string
  contentText?: string
  upNum?: number
  commentNum?: number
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

// BUG-31修复: 引入请求序列号守卫，切换学校时丢弃在途的旧学校响应，防止串校数据
let requestSeq = 0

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
  const seq = ++requestSeq
  if (pageNum === 1) loading.value = true
  try {
    // P0-3/V3-R4-03修复: requestType=cross 走后端跨校分支，后端仅绑定 targetSchoolId 参数
    // （非 cross 分支的 schoolId 由 JWT 锁定，不读客户端参数），必须传 targetSchoolId 才能切校
    const res = await contentApi.getHome({
      page: pageNum,
      pageSize: 10,
      requestType: 'cross',
      targetSchoolId: Number(currentSchoolId.value) || undefined,
    })
    if (seq !== requestSeq) return // 丢弃过期响应（BUG-31）
    const list = (res.list || []) as unknown as SquareContent[]
    contents.value = pageNum === 1 ? list : [...contents.value, ...list]
    hasMore.value = res.hasMore
    page.value = pageNum
  } catch {
    if (seq === requestSeq) Taro.showToast({ title: t('加载失败'), icon: 'none' })
  }
  finally {
    if (seq === requestSeq) { loading.value = false; Taro.stopPullDownRefresh() }
  }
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
  min-height: 100vh; background: var(--bg-primary);
  &__school-bar { display: flex; align-items: center; justify-content: space-between; padding: 20rpx 24rpx; background: var(--bg-card); border-bottom: 1rpx solid var(--separator); }
  &__school-name { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
  &__switch { font-size: var(--fs-24); color: var(--accent); }
  &__scroll { height: calc(100vh - 200rpx); }
  &__card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 12rpx 16rpx; }
  &__card-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12rpx; }
  &__card-user { font-size: var(--fs-26); color: var(--text-secondary); }
  &__card-school { font-size: var(--fs-22); color: var(--accent); background: var(--accent-bg); padding: 4rpx 12rpx; border-radius: 8rpx; }
  &__card-title { display: block; font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); margin-bottom: 8rpx; }
  &__card-content { display: block; font-size: var(--fs-26); color: var(--text-tertiary); line-height: 1.5; }
  &__card-footer { display: flex; gap: 24rpx; margin-top: 12rpx; }
  &__card-stat { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__card-time { font-size: var(--fs-22); color: var(--text-disabled); margin-left: auto; }
  &__loading, &__end { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
}
</style>
