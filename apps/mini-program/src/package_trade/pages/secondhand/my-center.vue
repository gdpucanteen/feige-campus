<template>
  <view class="sh-center">
    <CustomNavBar :title="t('交易中心')" show-back />
    <!-- 统计卡片 -->
    <view class="sh-center__stats">
      <view class="sh-center__stat-item">
        <text class="sh-center__stat-num">{{ stats.onSale }}</text>
        <text class="sh-center__stat-label">{{ t('在售中') }}</text>
      </view>
      <view class="sh-center__stat-item">
        <text class="sh-center__stat-num">{{ stats.sold }}</text>
        <text class="sh-center__stat-label">{{ t('已售出') }}</text>
      </view>
      <view class="sh-center__stat-item">
        <text class="sh-center__stat-num">{{ stats.bought }}</text>
        <text class="sh-center__stat-label">{{ t('已购买') }}</text>
      </view>
    </view>
    <!-- Tab 切换 -->
    <view class="sh-center__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['sh-center__tab', { 'sh-center__tab--active': activeTab === tab.value }]"
        @tap="switchTab(tab.value)">{{ tab.label }}</text>
    </view>
    <!-- 商品列表 -->
    <scroll-view scroll-y class="sh-center__scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="sh-center__card" @tap="goDetail(item.id)">
        <image v-if="item.orderImg" class="sh-center__card-img" :src="item.orderImg" mode="aspectFill" />
        <view class="sh-center__card-body">
          <text class="sh-center__card-title">{{ item.orderTitle }}</text>
          <text class="sh-center__card-price">¥{{ item.orderCost }}</text>
          <text class="sh-center__card-state" :class="`sh-center__card-state--${item.orderState}`">
            {{ stateText(item.orderState) }}
          </text>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="sh-center__empty">
        <text style="font-size: 80rpx">📦</text>
        <text class="sh-center__empty-text">{{ t('暂无数据') }}</text>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const activeTab = ref<'onsale' | 'sold' | 'bought'>('onsale')
const list = ref<SecondhandOrderResult[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const stats = reactive({ onSale: 0, sold: 0, bought: 0 })

const tabs = [
  { label: t('在售中'), value: 'onsale' as const },
  { label: t('已售出'), value: 'sold' as const },
  { label: t('已购买'), value: 'bought' as const },
]

useLoad(() => loadData(1))

const switchTab = (tab: 'onsale' | 'sold' | 'bought') => {
  activeTab.value = tab
  loadData(1)
}

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  // 竞态防护: 记录本次请求的 tab，完成后校验是否仍为当前 tab
  const requestTab = activeTab.value
  try {
    const stateMap = { onsale: 0, sold: 2, bought: 3 }
    const res = await secondhandApi.my({ page: p, pageSize: 10, schoolId: auth.schoolId, state: stateMap[requestTab] }) as { list: typeof list.value; hasMore: boolean; total?: number }
    // 若用户已切换到其他 tab，丢弃本次结果
    if (requestTab !== activeTab.value) return
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore
    page.value = p
    // 更新统计
    if (p === 1) {
      if (requestTab === 'onsale') stats.onSale = res.total || 0
      if (requestTab === 'sold') stats.sold = res.total || 0
      if (requestTab === 'bought') stats.bought = res.total || 0
    }
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const loadMore = () => { if (hasMore.value) loadData(page.value + 1) }
const stateText = (s: number) => ({ 0: t('在售'), 1: t('已预订'), 2: t('已售出'), 3: t('已下架') }[s] || t('未知'))
const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
</script>

<style lang="scss">
.sh-center {
  min-height: 100vh; background: #f5f5f5;
  &__stats { display: flex; background: linear-gradient(135deg, #4f46e5, #7c3aed); padding: 32rpx 0; }
  &__stat-item { flex: 1; display: flex; flex-direction: column; align-items: center; }
  &__stat-num { font-size: 40rpx; font-weight: 700; color: #fff; }
  &__stat-label { font-size: 24rpx; color: rgba(255,255,255,0.8); margin-top: 4rpx; }
  &__tabs { display: flex; background: #fff; border-bottom: 1rpx solid #eee; }
  &__tab { flex: 1; text-align: center; padding: 20rpx 0; font-size: 28rpx; color: #999; position: relative; }
  &__tab--active { color: #4f46e5; font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 4rpx; background: #4f46e5; border-radius: 2rpx; } }
  &__scroll { height: calc(100vh - 360rpx); }
  &__card { display: flex; background: #fff; margin: 12rpx 16rpx; border-radius: 16rpx; overflow: hidden; }
  &__card-img { width: 180rpx; height: 180rpx; flex-shrink: 0; }
  &__card-body { flex: 1; padding: 16rpx; display: flex; flex-direction: column; justify-content: space-between; }
  &__card-title { font-size: 28rpx; font-weight: 600; color: #333; }
  &__card-price { font-size: 32rpx; color: #ff4d4f; font-weight: 700; }
  &__card-state { font-size: 22rpx; padding: 4rpx 12rpx; border-radius: 8rpx; align-self: flex-start; }
  &__card-state--0 { color: #10b981; background: #d1fae5; }
  &__card-state--1 { color: #f59e0b; background: #fef3c7; }
  &__card-state--2 { color: #6b7280; background: #f3f4f6; }
  &__card-state--3 { color: #ef4444; background: #fee2e2; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
}
</style>
