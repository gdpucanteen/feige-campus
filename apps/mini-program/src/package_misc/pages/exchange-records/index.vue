<template>
  <view class="exchange-records-page">
    <CustomNavBar :title="t('兑换记录')" show-back />

    <view v-if="loading && records.length === 0" class="exchange-records-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!loading && records.length === 0" class="exchange-records-page__empty">
      <text style="font-size: 80rpx">📋</text>
      <text class="exchange-records-page__empty-text">{{ t('暂无兑换记录') }}</text>
    </view>

    <scroll-view v-else scroll-y class="exchange-records-page__list" @scrolltolower="loadMore">
      <view v-for="item in records" :key="item.id" class="exchange-records-page__card">
        <view class="exchange-records-page__card-info">
          <text class="exchange-records-page__card-item">商品ID: {{ item.itemId }}</text>
          <text class="exchange-records-page__card-points">-{{ item.pointsSpent }} 积分</text>
        </view>
        <view class="exchange-records-page__card-meta">
          <text class="exchange-records-page__card-status" :class="`exchange-records-page__card-status--${item.status}`">
            {{ statusMap[item.status] || item.status }}
          </text>
          <text class="exchange-records-page__card-time">{{ formatTime(item.createTime) }}</text>
        </view>
      </view>
      <view v-if="!hasMore" class="exchange-records-page__end"><text>{{ t('没有更多了~') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { exchangeApi, type ExchangeRecord } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)
const records = ref<ExchangeRecord[]>([])
const page = ref(1)
const hasMore = ref(true)

const statusMap: Record<string, string> = {
  completed: t('已完成'),
  pending: t('处理中'),
  failed: t('失败'),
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
    const res = await exchangeApi.records(page.value, 10)
    const list = res?.list || []
    if (isLoadMore) {
      records.value = [...records.value, ...list]
    } else {
      records.value = list
    }
    hasMore.value = list.length >= 10
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const formatTime = (dateStr: string) => {
  if (!dateStr) return ''
  const d = new Date(dateStr)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadData(true)
  }
}
</script>

<style lang="scss">
.exchange-records-page {
  min-height: 100vh; background: var(--bg-primary);
  &__loading, &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: 28rpx; }
  &__empty-text { font-size: 28rpx; color: var(--text-tertiary); margin-top: 16rpx; }
  &__list { padding: 16rpx; }
  &__card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
  &__card-info { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8rpx; }
  &__card-item { font-size: 28rpx; color: var(--text-primary); font-weight: 600; }
  &__card-points { font-size: 30rpx; color: var(--price); font-weight: 700; }
  &__card-meta { display: flex; align-items: center; justify-content: space-between; }
  &__card-status { font-size: 22rpx; padding: 4rpx 12rpx; border-radius: 16rpx; }
  &__card-status--completed { background: rgba(16, 185, 129, 0.10); color: var(--success); }
  &__card-status--pending { background: rgba(245, 158, 11, 0.10); color: #ef6c00; }
  &__card-status--failed { background: rgba(239, 68, 68, 0.08); color: var(--danger); }
  &__card-time { font-size: 22rpx; color: var(--text-disabled); }
  &__end { text-align: center; padding: 24rpx; font-size: 24rpx; color: var(--text-disabled); }
}
</style>
