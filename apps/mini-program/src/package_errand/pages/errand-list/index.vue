<template>
  <view class="errand-list-page">
    <CustomNavBar :title="t('跑腿大厅')" show-back />
    <scroll-view scroll-y class="errand-scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="errand-card" @tap="goDetail(item.id)">
        <view class="errand-card__header">
          <text class="errand-card__title">{{ item.orderTitle }}</text>
          <text class="errand-card__price">¥{{ item.orderCost }}</text>
        </view>
        <text class="errand-card__content">{{ item.orderContent }}</text>
        <view class="errand-card__footer">
          <text class="errand-card__route">📍 {{ item.orderStartPlace }} → {{ item.orderEndPlace }}</text>
          <text class="errand-card__state">{{ stateText(item.orderState) }}</text>
        </view>
      </view>
      <view v-if="list.length === 0" class="errand-empty"><text>{{ t('暂无跑腿订单') }}</text></view>
      <view v-if="hasMore && list.length > 0" class="errand-more"><text>{{ t('加载更多...') }}</text></view>
    </scroll-view>
    <view class="errand-fab" @tap="goPublish"><text style="font-size:48rpx">➕</text></view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

interface ErrandListItem {
  // BUG-1修复: 后端 ErrandOrder 实体主键序列化为 id（非 orderId）
  id: string
  orderTitle: string
  orderCost: number
  orderContent: string
  orderStartPlace: string
  orderEndPlace: string
  orderState: number
}

const { t } = useI18n()
const auth = useAuthStore()

const list = ref<ErrandListItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)

useLoad(() => loadData(1))
// BUG-15修复: 页面已开启 enablePullDownRefresh，必须注册处理器并停止动画
usePullDownRefresh(() => { loadData(1).finally(() => Taro.stopPullDownRefresh()) })
const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    const res = await errandApi.list({ page: p, pageSize: 10, schoolId: auth.schoolId }) as unknown as { list: ErrandListItem[]; hasMore: boolean }
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore; page.value = p
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false }
}
const loadMore = () => { if (hasMore.value) loadData(page.value + 1) }
// BUG-3修复: 状态码对齐后端 ErrandOrderState（0/1/2/5/7/10）
const stateText = (s: number) => ({ 0: t('待接单'), 1: t('已支付'), 2: t('已接单'), 5: t('已完成'), 7: t('申诉中'), 10: t('已取消') }[s] || t('未知'))
const goDetail = (id: string) => Taro.navigateTo({ url: `/package_errand/pages/errand-detail/index?id=${id}` })
const goPublish = () => Taro.navigateTo({ url: '/package_errand/pages/errand-publish/index' })
</script>

<style lang="scss">
.errand-list-page { min-height: 100vh; background: #f5f5f5; }
.errand-scroll { height: calc(100vh - 140rpx); }
.errand-card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.errand-card__header { display: flex; justify-content: space-between; align-items: center; }
.errand-card__title { font-size: 30rpx; font-weight: 600; flex: 1; }
.errand-card__price { font-size: 36rpx; color: #ff4d4f; font-weight: 700; }
.errand-card__content { display: block; font-size: 26rpx; color: #666; margin: 12rpx 0; }
.errand-card__footer { display: flex; justify-content: space-between; align-items: center; }
.errand-card__route { font-size: 22rpx; color: #999; }
.errand-card__state { font-size: 22rpx; color: #4f46e5; }
.errand-empty, .errand-more { text-align: center; padding: 48rpx; color: #ccc; font-size: 26rpx; }
.errand-fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); }
</style>
