<template>
  <view class="sh-center">
    <CustomNavBar :title="t('交易中心')" show-back />
    <!-- 统计卡片 -->
    <view class="sh-center__stats">
      <view class="sh-center__stat-item" @tap="switchTab('onsale')">
        <text class="sh-center__stat-num">{{ stats.onSale }}</text>
        <text class="sh-center__stat-label">{{ t('在售中') }}</text>
      </view>
      <view class="sh-center__stat-item" @tap="switchTab('sold')">
        <text class="sh-center__stat-num">{{ stats.sold }}</text>
        <text class="sh-center__stat-label">{{ t('已售出') }}</text>
      </view>
      <view class="sh-center__stat-item" @tap="switchTab('bought')">
        <text class="sh-center__stat-num">{{ stats.bought }}</text>
        <text class="sh-center__stat-label">{{ t('已购买') }}</text>
      </view>
    </view>
    <!-- P3: 资金明细入口 -->
    <view class="sh-center__finance">
      <view class="sh-center__finance-item" @tap="goIncome">
        <text style="font-size: 40rpx">💰</text>
        <text class="sh-center__finance-label">{{ t('收入明细') }}</text>
      </view>
      <view class="sh-center__finance-item" @tap="goSpending">
        <text style="font-size: 40rpx">📊</text>
        <text class="sh-center__finance-label">{{ t('支出明细') }}</text>
      </view>
    </view>
    <!-- Tab 切换 -->
    <view class="sh-center__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['sh-center__tab', { 'sh-center__tab--active': activeTab === tab.value }]"
        @tap="switchTab(tab.value)">{{ tab.label }}</text>
    </view>
    <!-- 商品列表 -->
    <scroll-view scroll-y class="sh-center__scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <view v-for="item in list" :key="item.id" class="sh-center__card" @tap="goDetail(item.id)">
        <image v-if="item.orderImg" class="sh-center__card-img" :src="item.orderImg" mode="aspectFill" />
        <view class="sh-center__card-body">
          <text class="sh-center__card-title">{{ item.orderTitle }}</text>
          <text class="sh-center__card-price">¥{{ formatPrice(item.orderCost) }}</text>
          <text class="sh-center__card-state" :class="`sh-center__card-state--${item.orderState}`">
            {{ stateText(item) }}
          </text>
          <!-- P2: 一键转卖按钮 (仅已售出商品显示) -->
          <button v-if="item.orderState === 2" size="mini" class="sh-center__resell-btn" @tap.stop="handleResell(item.id)">{{ t('一键转卖') }}</button>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="sh-center__empty">
        <text style="font-size: 80rpx">📦</text>
        <text class="sh-center__empty-text">{{ t('暂无数据') }}</text>
      </view>
      <view v-if="loading" class="sh-center__loading">
        <text>{{ t('加载中...') }}</text>
      </view>
      <view v-if="!hasMore && list.length > 0" class="sh-center__no-more">
        <text>{{ t('没有更多了') }}</text>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0-4/P0-6 修复:
 * - "已购买" tab 改用 purchased 接口（买家视角），不再映射 state=3
 * - pageSize→size, state→status 参数对齐后端
 * - 统计三个数字改为初始化时并行获取
 */
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const activeTab = ref<'onsale' | 'sold' | 'bought'>('onsale')
const list = ref<SecondhandOrderResult[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)
const stats = reactive({ onSale: 0, sold: 0, bought: 0 })

const tabs = [
  { label: t('在售中'), value: 'onsale' as const },
  { label: t('已售出'), value: 'sold' as const },
  { label: t('已购买'), value: 'bought' as const },
]

useLoad(() => {
  loadData(1)
  loadStats()
})

const switchTab = (tab: 'onsale' | 'sold' | 'bought') => {
  activeTab.value = tab
  loadData(1)
}

/** P0-4修复: 并行加载三个统计数字 */
const loadStats = async () => {
  try {
    const [onSaleRes, soldRes, boughtRes] = await Promise.all([
      secondhandApi.my({ page: 1, size: 1, status: 0 }),
      secondhandApi.my({ page: 1, size: 1, status: 2 }),
      secondhandApi.purchased({ page: 1, size: 1, status: 2 }),
    ])
    stats.onSale = (onSaleRes as { total?: number }).total || 0
    stats.sold = (soldRes as { total?: number }).total || 0
    stats.bought = (boughtRes as { total?: number }).total || 0
  } catch {
    // 静默失败，不影响页面使用
  }
}

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  const requestTab = activeTab.value
  try {
    // P0-6修复: size/status 参数名对齐
    // P0-4修复: bought tab 使用 purchased 接口
    const statusMap: Record<string, number> = { onsale: 0, sold: 2, bought: 2 }
    const apiCall = requestTab === 'bought'
      ? secondhandApi.purchased({ page: p, size: 10, status: statusMap[requestTab] })
      : secondhandApi.my({ page: p, size: 10, status: statusMap[requestTab] })
    const res = await apiCall as { list: SecondhandOrderResult[]; hasMore: boolean }
    if (requestTab !== activeTab.value) return
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore
    page.value = p
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const onRefresh = async () => {
  refreshing.value = true
  await Promise.all([loadData(1), loadStats()])
  refreshing.value = false
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

const stateText = (item: SecondhandOrderResult): string => {
  // 卖家视角状态文案
  if (activeTab.value === 'bought') {
    // 买家视角
    if (item.orderState === 1) return t('待付款')
    if (item.orderState === 2 && item.escrowState === 0) return t('待收货')
    if (item.orderState === 2 && item.escrowState === 1) return t('已完成')
    if (item.orderState === 2 && item.escrowState === 2) return t('已退款')
  } else {
    // 卖家视角
    const map: Record<number, string> = { 0: t('在售'), 1: t('已预订'), 2: t('已售出'), 3: t('已下架') }
    return map[item.orderState] || t('未知')
  }
  return t('未知')
}

const formatPrice = (price: number | string | undefined): string => {
  if (price === null || price === undefined) return '0.00'
  const n = typeof price === 'string' ? parseFloat(price) : price
  return n.toFixed(2)
}

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })

/** P2: 一键转卖 */
const handleResell = async (itemId: string) => {
  try {
    const data = await secondhandApi.resell(itemId)
    // 跳转到发布页，传递预填数据
    const params = encodeURIComponent(JSON.stringify(data))
    Taro.navigateTo({ url: `/package_trade/pages/secondhand/publish?resellData=${params}` })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

/** P3: 收入明细 */
const goIncome = () => {
  Taro.showToast({ title: t('功能开发中'), icon: 'none' })
  // TODO: 跳转收入明细页 secondhandApi.income()
}

/** P3: 支出明细 */
const goSpending = () => {
  Taro.showToast({ title: t('功能开发中'), icon: 'none' })
  // TODO: 跳转支出明细页 secondhandApi.spending()
}
</script>

<style lang="scss">
.sh-center {
  min-height: 100vh; background: #f5f5f5;
  &__stats { display: flex; background: linear-gradient(135deg, #4f46e5, #7c3aed); padding: 32rpx 0; }
  &__stat-item { flex: 1; display: flex; flex-direction: column; align-items: center; }
  &__stat-num { font-size: 40rpx; font-weight: 700; color: #fff; }
  &__stat-label { font-size: 24rpx; color: rgba(255,255,255,0.8); margin-top: 4rpx; }
  &__finance { display: flex; background: #fff; padding: 24rpx 0; margin-bottom: 12rpx; }
  &__finance-item { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
  &__finance-label { font-size: 24rpx; color: #666; }
  &__tabs { display: flex; background: #fff; border-bottom: 1rpx solid #eee; }
  &__tab { flex: 1; text-align: center; padding: 20rpx 0; font-size: 28rpx; color: #999; position: relative; }
  &__tab--active { color: #4f46e5; font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 4rpx; background: #4f46e5; border-radius: 2rpx; } }
  &__scroll { height: calc(100vh - 360rpx); }
  &__card { display: flex; background: #fff; margin: 12rpx 16rpx; border-radius: 16rpx; overflow: hidden; }
  &__card-img { width: 180rpx; height: 180rpx; flex-shrink: 0; }
  &__card-body { flex: 1; padding: 16rpx; display: flex; flex-direction: column; justify-content: space-between; position: relative; }
  &__resell-btn { position: absolute; right: 16rpx; bottom: 16rpx; font-size: 22rpx; background: #4f46e5; color: #fff; border-radius: 20rpx; }
  &__card-title { font-size: 28rpx; font-weight: 600; color: #333; }
  &__card-price { font-size: 32rpx; color: #ff4d4f; font-weight: 700; }
  &__card-state { font-size: 22rpx; padding: 4rpx 12rpx; border-radius: 8rpx; align-self: flex-start; }
  &__card-state--0 { color: #10b981; background: #d1fae5; }
  &__card-state--1 { color: #f59e0b; background: #fef3c7; }
  &__card-state--2 { color: #6b7280; background: #f3f4f6; }
  &__card-state--3 { color: #ef4444; background: #fee2e2; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__loading { text-align: center; padding: 24rpx; font-size: 24rpx; color: #999; }
  &__no-more { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
}
</style>
