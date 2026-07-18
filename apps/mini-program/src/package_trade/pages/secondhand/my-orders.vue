<template>
  <view class="sh-orders">
    <CustomNavBar title="我的订单" show-back />
    <!-- Tab 切换 -->
    <view class="sh-orders__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['sh-orders__tab', { 'sh-orders__tab--active': activeTab === tab.value }]"
        @tap="switchTab(tab.value)">{{ tab.label }}</text>
    </view>
    <!-- 订单列表 -->
    <scroll-view scroll-y class="sh-orders__scroll" @scrolltolower="loadMore">
      <view v-for="order in list" :key="order.orderId || order.id" class="sh-orders__card">
        <view class="sh-orders__card-header">
          <text class="sh-orders__order-num">订单号: {{ order.orderNum || order.id }}</text>
          <text class="sh-orders__order-state" :class="`sh-orders__order-state--${order.state}`">
            {{ stateText(order.state) }}
          </text>
        </view>
        <view class="sh-orders__card-body">
          <image v-if="order.orderImg" class="sh-orders__card-img" :src="order.orderImg" mode="aspectFill" />
          <view class="sh-orders__card-info">
            <text class="sh-orders__card-title">{{ order.orderTitle }}</text>
            <text class="sh-orders__card-price">¥{{ order.orderCost }}</text>
          </view>
        </view>
        <view class="sh-orders__card-footer">
          <text class="sh-orders__card-time">{{ order.createTime }}</text>
          <view class="sh-orders__card-actions">
            <button v-if="order.state === 0" size="mini" @tap.stop="handlePay(order)">立即付款</button>
            <button v-if="order.state === 1" size="mini" @tap.stop="handleConfirm(order)">确认收货</button>
            <button v-if="order.state === 2" size="mini" @tap.stop="handleReview(order)">评价</button>
          </view>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="sh-orders__empty">
        <text style="font-size: 80rpx">🛒</text>
        <text class="sh-orders__empty-text">暂无订单</text>
      </view>
    </scroll-view>

    <!-- D15修复: 自定义评价弹窗（替代不兼容的 showModal editable） -->
    <view v-if="showReviewDialog" class="sh-orders__review-mask" @tap="showReviewDialog = false">
      <view class="sh-orders__review-dialog" @tap.stop>
        <view class="sh-orders__review-title">评价订单</view>
        <textarea class="sh-orders__review-input" v-model="reviewText" placeholder="请输入评价内容..." maxlength="500" :auto-height="true" />
        <view class="sh-orders__review-actions">
          <button class="sh-orders__review-cancel" @tap="showReviewDialog = false">取消</button>
          <button class="sh-orders__review-submit" @tap="submitReview">提交评价</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi, paymentApi, commonApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const activeTab = ref<'all' | 'unpaid' | 'done'>('all')
const list = ref<any[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const showReviewDialog = ref(false)
const reviewOrder = ref<any>(null)
const reviewText = ref('')

const tabs = [
  { label: '全部', value: 'all' as const },
  { label: '待付款', value: 'unpaid' as const },
  { label: '已完成', value: 'done' as const },
]

useLoad(() => loadData(1))

const switchTab = (tab: 'all' | 'unpaid' | 'done') => {
  activeTab.value = tab
  loadData(1)
}

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    const stateMap = { all: undefined, unpaid: 0, done: 2 }
    const res: any = await secondhandApi.my({ page: p, pageSize: 10, schoolId: auth.schoolId, state: stateMap[activeTab.value] })
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore
    page.value = p
  } catch { Taro.showToast({ title: '加载失败', icon: 'none' }) }
  finally { loading.value = false }
}

const loadMore = () => { if (hasMore.value) loadData(page.value + 1) }
const stateText = (s: number) => ({ 0: '待付款', 1: '待收货', 2: '已完成', 3: '已取消' }[s] || '未知')

const handlePay = (order: any) => {
  // 修复: 补全title参数，否则支付页商品名称为空
  const title = encodeURIComponent(order.orderTitle || '二手商品')
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/payment?orderNum=${order.orderNum}&amount=${order.orderCost}&secondHandId=${order.id}&title=${title}` })
}
const handleConfirm = (order: any) => {
  Taro.showModal({
    title: '确认收货', content: '确认已收到商品？',
    success: async (res) => {
      if (res.confirm) {
        try {
          await secondhandApi.updateStatus(order.id, 2)
          Taro.showToast({ title: '已确认', icon: 'success' })
          loadData(1)
        } catch { Taro.showToast({ title: '操作失败', icon: 'none' }) }
      }
    }
  })
}
const handleReview = (order: any) => {
  // D15修复: 不使用 showModal editable（微信不兼容），改为自定义弹窗收集评价
  reviewOrder.value = order
  reviewText.value = ''
  showReviewDialog.value = true
}

const submitReview = async () => {
  if (!reviewText.value.trim()) {
    Taro.showToast({ title: '请输入评价内容', icon: 'none' })
    return
  }
  try {
    // 调用评论接口发布二手交易评价
    await commonApi.comment(reviewOrder.value.id, {
      content: reviewText.value.trim(),
      type: 'secondhand_review',
    } as Record<string, string | number | boolean | undefined>)
    Taro.showToast({ title: '评价成功', icon: 'success' })
    showReviewDialog.value = false
    loadData(1)
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '评价失败', icon: 'none' })
  }
}
</script>

<style lang="scss">
.sh-orders {
  min-height: 100vh; background: #f5f5f5;
  &__tabs { display: flex; background: #fff; border-bottom: 1rpx solid #eee; }
  &__tab { flex: 1; text-align: center; padding: 20rpx 0; font-size: 28rpx; color: #999; position: relative; }
  &__tab--active { color: #4f46e5; font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 4rpx; background: #4f46e5; border-radius: 2rpx; } }
  &__scroll { height: calc(100vh - 200rpx); }
  &__card { background: #fff; margin: 12rpx 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__card-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16rpx; }
  &__order-num { font-size: 22rpx; color: #999; }
  &__order-state { font-size: 24rpx; font-weight: 600; }
  &__order-state--0 { color: #ff4d4f; }
  &__order-state--1 { color: #f59e0b; }
  &__order-state--2 { color: #10b981; }
  &__order-state--3 { color: #999; }
  &__card-body { display: flex; gap: 16rpx; }
  &__card-img { width: 140rpx; height: 140rpx; border-radius: 12rpx; flex-shrink: 0; }
  &__card-info { flex: 1; display: flex; flex-direction: column; justify-content: space-between; }
  &__card-title { font-size: 28rpx; font-weight: 600; color: #333; }
  &__card-price { font-size: 32rpx; color: #ff4d4f; font-weight: 700; }
  &__card-footer { display: flex; justify-content: space-between; align-items: center; margin-top: 16rpx; padding-top: 16rpx; border-top: 1rpx solid #f5f5f5; }
  &__card-time { font-size: 22rpx; color: #ccc; }
  &__card-actions { display: flex; gap: 12rpx; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__review-mask { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 999; }
  &__review-dialog { width: 80%; background: #fff; border-radius: 16rpx; padding: 32rpx; }
  &__review-title { font-size: 32rpx; font-weight: 600; color: #333; margin-bottom: 24rpx; text-align: center; }
  &__review-input { width: 100%; min-height: 200rpx; background: #f5f5f5; border-radius: 12rpx; padding: 20rpx; font-size: 28rpx; box-sizing: border-box; margin-bottom: 24rpx; }
  &__review-actions { display: flex; gap: 16rpx; }
  &__review-cancel { flex: 1; height: 72rpx; background: #f5f5f5; color: #666; border-radius: 36rpx; font-size: 28rpx; border: none; }
  &__review-submit { flex: 1; height: 72rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; font-size: 28rpx; border: none; }
}
</style>
