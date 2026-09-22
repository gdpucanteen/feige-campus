<template>
  <view class="clock-in-records-page">
    <CustomNavBar :title="t('打卡记录')" show-back />

    <view v-if="loading && records.length === 0" class="clock-in-records-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!loading && records.length === 0" class="clock-in-records-page__empty">
      <view class="medal medal--accent"><view class="fi fi--xl fi-calendar" /></view>
      <text class="clock-in-records-page__empty-text">{{ t('暂无打卡记录') }}</text>
    </view>

    <scroll-view v-else scroll-y class="clock-in-records-page__list">
      <view v-for="item in records" :key="item.id" class="clock-in-records-page__card">
        <view class="clock-in-records-page__card-date">
          <text class="clock-in-records-page__date-text">{{ formatDate(item.clockDate) }}</text>
          <text class="clock-in-records-page__time-text">{{ formatTime(item.clockDate) }}</text>
        </view>
        <view class="clock-in-records-page__card-content">
          <text class="clock-in-records-page__content-label">第 {{ item.dayIndex || 1 }} 天打卡</text>
          <text class="clock-in-records-page__content-link" :class="`clock-in-records-page__state--${item.state}`">{{ stateMap[item.state] || t('未知') }}</text>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { clockInApi, type ClockInRecord } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)
const records = ref<ClockInRecord[]>([])
const activityId = ref('')

useLoad((options) => {
  activityId.value = options?.activityId || ''
  loadData()
})

const loadData = async () => {
  if (!activityId.value) {
    Taro.showToast({ title: t('缺少活动ID'), icon: 'none' })
    loading.value = false
    return
  }
  try {
    const res = await clockInApi.myRecords(activityId.value)
    records.value = res || []
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const stateMap: Record<number, string> = {
  0: t('待支付'),
  1: t('已打卡'),
  2: t('已完成全部'),
}

const formatDate = (dateStr: string) => {
  if (!dateStr) return ''
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const d = new Date(dateStr.replace(' ', 'T'))
  return `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日`
}

const formatTime = (dateStr: string) => {
  if (!dateStr) return ''
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const d = new Date(dateStr.replace(' ', 'T'))
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}
</script>

<style lang="scss">
.clock-in-records-page {
  min-height: 100vh; background: var(--bg-primary);
  &__loading, &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__list { padding: 16rpx; }
  &__card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
  &__card-date { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8rpx; }
  &__date-text { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__time-text { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__card-content { display: flex; align-items: center; gap: 8rpx; }
  &__content-label { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__content-link { font-size: var(--fs-24); color: var(--accent); }
}
</style>
