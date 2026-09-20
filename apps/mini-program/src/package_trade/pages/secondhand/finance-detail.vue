<template>
  <view class="finance-detail">
    <CustomNavBar :title="pageTitle" show-back />
    <view class="finance-detail__summary">
      <text class="finance-detail__summary-label">{{ t('已加载交易合计') }}</text>
      <text class="finance-detail__summary-amount">¥{{ totalAmount }}</text>
    </view>

    <scroll-view
      scroll-y
      class="finance-detail__scroll"
      refresher-enabled
      :refresher-triggered="refreshing"
      @scrolltolower="loadMore"
      @refresherrefresh="onRefresh"
    >
      <view v-for="item in list" :key="item.id" class="finance-detail__item">
        <view class="finance-detail__item-main">
          <text class="finance-detail__item-title">{{ item.orderTitle || t('交易订单') }}</text>
          <text class="finance-detail__item-time">{{ formatTime(item.confirmTime || item.finishTime || item.createTime) }}</text>
        </view>
        <text :class="['finance-detail__item-amount', type === 'spending' ? 'finance-detail__item-amount--expense' : '']">
          {{ type === 'income' ? '+' : '-' }}¥{{ formatPrice(item.orderCost) }}
        </text>
      </view>

      <view v-if="list.length === 0 && !loading" class="finance-detail__empty">
        <text class="finance-detail__empty-title">{{ t('暂无交易记录') }}</text>
        <text class="finance-detail__empty-hint">{{ t('完成交易后，资金明细会显示在这里') }}</text>
      </view>
      <view v-if="loading" class="finance-detail__status">{{ t('加载中...') }}</view>
      <view v-else-if="!hasMore && list.length > 0" class="finance-detail__status">{{ t('没有更多了') }}</view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import { useI18n } from 'vue-i18n'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { formatCents, formatPrice, normalizeFinancePage, toCents } from './finance-detail.utils'

const { t } = useI18n()
const type = ref<'income' | 'spending'>('income')
const list = ref<SecondhandOrderResult[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)

const pageTitle = computed(() => type.value === 'income' ? t('收入明细') : t('支出明细'))
const totalAmount = computed(() => formatCents(list.value.reduce((sum, item) => sum + toCents(item.orderCost), 0)))

async function loadData(nextPage: number) {
  if (loading.value || (!hasMore.value && nextPage > 1)) return
  loading.value = true
  try {
    const response = type.value === 'income'
      ? await secondhandApi.income(nextPage, 10)
      : await secondhandApi.spending(nextPage, 10)
    const normalized = normalizeFinancePage(response, nextPage)
    list.value = nextPage === 1 ? normalized.list : [...list.value, ...normalized.list]
    page.value = nextPage
    hasMore.value = normalized.hasMore
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

useLoad((options) => {
  if (options?.type === 'spending') type.value = 'spending'
  loadData(1)
})

function loadMore() {
  if (!loading.value && hasMore.value) loadData(page.value + 1)
}

async function onRefresh() {
  refreshing.value = true
  await loadData(1)
  refreshing.value = false
}

function formatTime(value: string | undefined): string {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}
</script>

<style lang="scss">
.finance-detail {
  min-height: 100vh;
  background: var(--bg-primary);

  &__summary {
    display: flex;
    flex-direction: column;
    gap: 12rpx;
    padding: 32rpx 24rpx;
    background: var(--bg-card);
  }

  &__summary-label { color: var(--text-secondary); font-size: var(--fs-24); }
  &__summary-amount { color: var(--text-primary); font-size: var(--fs-48); font-weight: 700; }
  &__scroll { height: calc(100vh - 230rpx); }

  &__item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 24rpx;
    margin: 12rpx 16rpx;
    padding: 24rpx;
    border-radius: 12rpx;
    background: var(--bg-card);
  }

  &__item-main { display: flex; flex: 1; min-width: 0; flex-direction: column; gap: 8rpx; }
  &__item-title { overflow: hidden; color: var(--text-primary); font-size: var(--fs-28); text-overflow: ellipsis; white-space: nowrap; }
  &__item-time { color: var(--text-tertiary); font-size: var(--fs-22); }
  &__item-amount { flex-shrink: 0; color: var(--success); font-size: var(--fs-30); font-weight: 700; }
  &__item-amount--expense { color: var(--danger); }
  &__empty { display: flex; flex-direction: column; align-items: center; gap: 12rpx; padding: 160rpx 24rpx; }
  &__empty-title { color: var(--text-secondary); font-size: var(--fs-28); }
  &__empty-hint { color: var(--text-tertiary); font-size: var(--fs-24); text-align: center; }
  &__status { padding: 24rpx; color: var(--text-tertiary); font-size: var(--fs-24); text-align: center; }
}
</style>
