<template>
  <view class="my-posts-page">
    <CustomNavBar :title="t('我创建的')" show-back />

    <!-- 分类筛选 -->
    <scroll-view v-if="kindList.length > 0" scroll-x class="kind-bar" enhanced :show-scrollbar="false">
      <view
        v-for="item in kindList"
        :key="item.kindId"
        class="kind-item t-press"
        :class="{ 'kind-item--active': selectedKindId === item.kindId }"
        hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="selectKind(item.kindId)">
        {{ item.kindName }}
      </view>
    </scroll-view>

    <Skeleton v-if="loading && list.length === 0" />
    <view v-else-if="list.length === 0" class="empty">
      <text>{{ t('暂未创建任何组局') }}</text>
    </view>
    <scroll-view v-else scroll-y class="list-scroll" @scrolltolower="loadMore">
      <view v-for="item in filteredList" :key="item.id" class="party-card">
        <view class="party-card__head">
          <text class="party-card__kind">{{ findKindName(item.kindId) }}</text>
          <view class="party-card__head-right">
            <text class="party-card__count">{{ item.numJoin || 0 }}/{{ item.num || '∞' }}</text>
            <text class="party-card__manage t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goManage(item.id)">{{ t('管理') }}</text>
          </view>
        </view>
        <text class="party-card__title">{{ item.title }}</text>
        <text class="party-card__detail">{{ item.detail }}</text>
        <view class="party-card__footer">
          <view class="party-card__time u-inline-row"><view class="fi fi--xs fi-clock" /><text>{{ formatTime(item.time) }}</text></view>
          <view class="party-card__place u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ item.address || t('未知') }}</text></view>
        </view>
      </view>
      <view v-if="loading" class="loading-text"><text>{{ t('加载中...') }}</text></view>
      <view v-else-if="!hasMore" class="loading-text"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { partyApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface PartyItem {
  id: string
  title?: string
  detail?: string
  kindId: number
  kindName?: string
  time: string
  address?: string
  num?: number
  numJoin?: number
}
interface KindItem {
  kindId: number
  kindName: string
}
interface PageRes {
  list?: PartyItem[]
}

const list = ref<PartyItem[]>([])
const kindList = ref<KindItem[]>([])
// BUG-14修复: 初始 false — loading 现在会阻断并发请求，初始 true 会导致首次 loadData 被守卫拦截
const loading = ref(false)
const page = ref(1)
const hasMore = ref(true)
const selectedKindId = ref<number | null>(null)

const filteredList = computed(() => {
  if (selectedKindId.value === null) return list.value
  return list.value.filter(item => item.kindId === selectedKindId.value)
})

useLoad(() => {
  loadKindList()
  loadData()
})

usePullDownRefresh(() => { page.value = 1; loadData() })

const loadKindList = async () => {
  try { kindList.value = (await partyApi.kindList()) as KindItem[] || [] } catch (e) { console.warn('加载组局分类失败', e) }
}

// BUG-14修复: 请求前统一置位 loading 防止 scrolltolower 连续触发并发请求；
// 页码在 loadData 内推进并回写，避免"先 page++ 再发现请求中"导致跳页
const loadData = async (isLoadMore = false) => {
  if (loading.value) return
  loading.value = true
  const reqPage = isLoadMore ? page.value + 1 : 1
  try {
    const res = await partyApi.myPosts({ page: reqPage, pageSize: 10 }) as unknown as PageRes
    const records = res.list || []
    list.value = isLoadMore ? [...list.value, ...records] : records
    hasMore.value = records.length === 10
    page.value = reqPage
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false; Taro.stopPullDownRefresh() }
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(true) }

const selectKind = (kindId: number) => {
  selectedKindId.value = selectedKindId.value === kindId ? null : kindId
}

const findKindName = (kindId: number) => {
  const kind = kindList.value.find(k => k.kindId === kindId)
  return kind ? kind.kindName : t('未知分类')
}

const goManage = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/party/manage/index?id=${id}` })

const formatTime = (t: string) => {
  if (!t) return ''
  return t.replace('T', ' ').substring(0, 16)
}
</script>

<style lang="scss">
.my-posts-page { min-height: 100vh; background: var(--bg-primary); }
.kind-bar { white-space: nowrap; padding: 16rpx 24rpx; background: var(--bg-card); border-bottom: 1rpx solid var(--border-light); }
.kind-item {
  display: inline-block; padding: 10rpx 24rpx; margin-right: 12rpx;
  border-radius: 999rpx; background: var(--bg-primary); color: var(--text-secondary);
  font-size: var(--fs-24); font-weight: 600;
}
.kind-item--active { background: var(--accent-bg); color: var(--accent); }

.list-scroll { height: calc(100vh - 200rpx); }
.party-card {
  background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 16rpx;
  &__head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12rpx; }
  &__head-right { display: flex; align-items: center; gap: 12rpx; }
  &__kind { font-size: var(--fs-22); color: var(--accent); background: var(--accent-bg); padding: 4rpx 16rpx; border-radius: 8rpx; }
  &__count { font-size: var(--fs-24); color: var(--accent); background: var(--info-bg); padding: 4rpx 16rpx; border-radius: 999rpx; }
  &__manage { font-size: var(--fs-24); color: var(--price); padding: 4rpx 16rpx; border: 1rpx solid var(--price); border-radius: 8rpx; }
  &__title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; }
  &__detail { font-size: var(--fs-26); color: var(--text-secondary); margin: 8rpx 0; display: block;
    overflow: hidden; text-overflow: ellipsis; display: -webkit-box;
    -webkit-line-clamp: 2; -webkit-box-orient: vertical;
  }
  &__footer { display: flex; justify-content: space-between; font-size: var(--fs-22); color: var(--text-tertiary); margin-top: 12rpx; }
}

.empty { display: flex; justify-content: center; align-items: center; height: 60vh; color: var(--text-tertiary); font-size: var(--fs-28); }
.loading-text { text-align: center; padding: 32rpx; color: var(--text-disabled); font-size: var(--fs-24); }
</style>
