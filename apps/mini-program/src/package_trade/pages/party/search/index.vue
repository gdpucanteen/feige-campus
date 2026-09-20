<template>
  <view class="search-party-page">
    <CustomNavBar :title="t('搜索组局')" show-back />

    <!-- 搜索框 -->
    <view class="search-bar">
      <view class="search-box">
        <view class="search-icon fi fi--md fi-search" />
        <input
          v-model="keyword"
          class="search-input"
          :placeholder="t('输入关键词搜索组局')"
          confirm-type="search"
          @confirm="handleSearch"
        />
      </view>
      <text class="search-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleSearch">{{ t('搜索') }}</text>
    </view>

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

    <!-- 搜索结果 -->
    <Skeleton v-if="loading && list.length === 0" />
    <view v-else-if="hasSearched && list.length === 0" class="empty">
      <text>{{ t('未找到相关组局') }}</text>
    </view>
    <view v-else-if="!hasSearched" class="empty">
      <text>{{ t('输入关键词开始搜索') }}</text>
    </view>
    <scroll-view v-else scroll-y class="list-scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="party-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
        <view class="party-card__head">
          <text class="party-card__kind">{{ findKindName(item.kindId) }}</text>
          <text class="party-card__count">{{ item.numJoin || 0 }}/{{ item.num || '∞' }}</text>
        </view>
        <text class="party-card__title">{{ item.title }}</text>
        <text class="party-card__detail">{{ item.detail }}</text>
        <view class="party-card__footer">
          <view class="party-card__time u-inline-row"><view class="fi fi--xs fi-clock" /><text>{{ formatTime(item.time) }}</text></view>
          <view class="party-card__place u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ item.address || t('未知') }}</text></view>
        </view>
      </view>
      <view v-if="loading" class="loading-text"><text>{{ t('加载中...') }}</text></view>
      <view v-else-if="!hasMore && list.length > 0" class="loading-text"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { partyApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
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

const auth = useAuthStore()
const keyword = ref('')
const list = ref<PartyItem[]>([])
const kindList = ref<KindItem[]>([])
const loading = ref(false)
const hasSearched = ref(false)
const page = ref(1)
const hasMore = ref(true)
const selectedKindId = ref<number | null>(null)

useLoad((options) => {
  loadKindList()
  if (options?.keyWord) {
    keyword.value = options.keyWord
    handleSearch()
  }
})

const loadKindList = async () => {
  try { kindList.value = (await partyApi.kindList()) as KindItem[] || [] } catch (e) { console.warn('加载组局分类失败', e) }
}

const handleSearch = () => {
  if (!keyword.value.trim()) {
    Taro.showToast({ title: t('请输入搜索内容'), icon: 'none' }); return
  }
  hasSearched.value = true
  page.value = 1
  loadData()
}

const loadData = async (isLoadMore = false) => {
  if (!isLoadMore) { page.value = 1; loading.value = true }
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      keyword: keyword.value,
      page: page.value,
      pageSize: 10,
      schoolId: auth.schoolId,
    }
    if (selectedKindId.value) params.kindId = selectedKindId.value
    const res = await partyApi.search(params) as unknown as PageRes
    if (isLoadMore) { list.value = [...list.value, ...(res.list || [])]; hasMore.value = (res.list || []).length === 10 }
    else { list.value = res.list || []; hasMore.value = (res.list || []).length === 10 }
  } catch { Taro.showToast({ title: t('搜索失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const loadMore = () => { if (hasMore.value && !loading.value) { page.value++; loadData(true) } }

const selectKind = (kindId: number) => {
  selectedKindId.value = selectedKindId.value === kindId ? null : kindId
  if (hasSearched.value) handleSearch()
}

const findKindName = (kindId: number) => {
  const kind = kindList.value.find(k => k.kindId === kindId)
  return kind ? kind.kindName : t('未知分类')
}

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/party-detail/index?id=${id}` })

const formatTime = (t: string) => {
  if (!t) return ''
  return t.replace('T', ' ').substring(0, 16)
}
</script>

<style lang="scss">
.search-party-page { min-height: 100vh; background: var(--bg-primary); }
.search-bar {
  display: flex; align-items: center; padding: 16rpx 24rpx; background: var(--bg-card);
}
.search-box {
  flex: 1; display: flex; align-items: center; background: var(--bg-primary);
  border-radius: 32rpx; padding: 0 24rpx; height: 72rpx;
}
.search-icon { font-size: var(--fs-28); margin-right: 12rpx; }
.search-input { flex: 1; font-size: var(--fs-28); }
.search-btn { margin-left: 16rpx; color: var(--accent); font-size: var(--fs-28); padding: 8rpx 16rpx; }

.kind-bar { white-space: nowrap; padding: 16rpx 24rpx; background: var(--bg-card); border-bottom: 1rpx solid var(--border-light); }
.kind-item {
  display: inline-block; padding: 10rpx 24rpx; margin-right: 12rpx;
  border-radius: 999rpx; background: var(--bg-primary); color: var(--text-secondary);
  font-size: var(--fs-24); font-weight: 600;
}
.kind-item--active { background: var(--accent-bg); color: var(--accent); }

.list-scroll { height: calc(100vh - 280rpx); }
.party-card {
  background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 16rpx;
  &__head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12rpx; }
  &__kind { font-size: var(--fs-22); color: var(--accent); background: var(--accent-bg); padding: 4rpx 16rpx; border-radius: 8rpx; }
  &__count { font-size: var(--fs-24); color: var(--accent); background: var(--info-bg); padding: 4rpx 16rpx; border-radius: 999rpx; }
  &__title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; }
  &__detail { font-size: var(--fs-26); color: var(--text-secondary); margin: 8rpx 0; display: block;
    overflow: hidden; text-overflow: ellipsis; display: -webkit-box;
    -webkit-line-clamp: 2; -webkit-box-orient: vertical;
  }
  &__footer { display: flex; justify-content: space-between; font-size: var(--fs-22); color: var(--text-tertiary); margin-top: 12rpx; }
}

.empty { display: flex; justify-content: center; align-items: center; height: 50vh; color: var(--text-tertiary); font-size: var(--fs-28); }
.loading-text { text-align: center; padding: 32rpx; color: var(--text-disabled); font-size: var(--fs-24); }
</style>
