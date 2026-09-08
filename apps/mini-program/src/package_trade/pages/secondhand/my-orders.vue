<template>
  <view class="sh-orders">
    <CustomNavBar :title="t('我的订单')" show-back />
    <!-- Tab 切换 — P0-6修复: status 参数对齐后端 -->
    <view class="sh-orders__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['sh-orders__tab', { 'sh-orders__tab--active': activeTab === tab.value }]"
        @tap="switchTab(tab.value)">{{ tab.label }}</text>
    </view>
    <!-- 订单列表 -->
    <scroll-view scroll-y class="sh-orders__scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <view v-for="order in list" :key="order.id" class="sh-orders__card">
        <view class="sh-orders__card-header">
          <text class="sh-orders__order-num">{{ t('订单号') }}: {{ order.orderPayNumber || order.id }}</text>
          <text class="sh-orders__order-state" :class="`sh-orders__order-state--${buyerState(order)}`">
            {{ buyerStateText(order) }}
          </text>
        </view>
        <view class="sh-orders__card-body" @tap="goDetail(order.id)">
          <image v-if="order.orderImg" class="sh-orders__card-img" :src="order.orderImg" mode="aspectFill" />
          <view class="sh-orders__card-info">
            <text class="sh-orders__card-title">{{ order.orderTitle }}</text>
            <text class="sh-orders__card-price">¥{{ formatPrice(order.orderCost) }}</text>
          </view>
        </view>
        <view class="sh-orders__card-footer">
          <text class="sh-orders__card-time">{{ formatTime(order.createTime) }}</text>
          <view class="sh-orders__card-actions">
            <!-- P0-4修复: 待支付状态显示"去支付" -->
            <button v-if="getBuyerState(order) === 'unpaid'" size="mini" class="uni-btn-warn" @tap.stop="handlePay(order)">{{ t('去支付') }}</button>
            <!-- P0-1修复: 待收货状态显示"确认收货" — 调用 confirm 端点 -->
            <button v-if="getBuyerState(order) === 'receiving'" size="mini" class="uni-btn-primary" @tap.stop="handleConfirm(order)">{{ t('确认收货') }}</button>
            <!-- P1: 待收货状态显示"申请退款" -->
            <button v-if="getBuyerState(order) === 'receiving'" size="mini" @tap.stop="handleRefund(order)">{{ t('申请退款') }}</button>
            <!-- P1: 退款申请中状态显示“退款处理中” -->
            <text v-if="getBuyerState(order) === 'refund_pending'" class="sh-orders__refund-pending">{{ t('退款处理中') }}</text>
            <!-- P2: 已完成状态显示“去评价” -->
            <button v-if="getBuyerState(order) === 'done'" size="mini" @tap.stop="handleReview(order)">{{ t('评价') }}</button>
          </view>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="sh-orders__empty">
        <text style="font-size: 80rpx">🛒</text>
        <text class="sh-orders__empty-text">{{ t('暂无订单') }}</text>
      </view>
      <view v-if="loading" class="sh-orders__loading">
        <text>{{ t('加载中...') }}</text>
      </view>
      <view v-if="!hasMore && list.length > 0" class="sh-orders__no-more">
        <text>{{ t('没有更多了') }}</text>
      </view>
    </scroll-view>

    <!-- BUG-13修复: 自定义输入弹窗，替代 showModal editable（部分微信版本 content 恒 undefined 导致流程卡死） -->
    <view v-if="inputDialog.visible" class="input-dialog" @tap="closeInputDialog">
      <view class="input-dialog__content" @tap.stop>
        <view class="input-dialog__title">{{ inputDialog.title }}</view>
        <textarea
          v-model="inputDialog.value"
          class="input-dialog__textarea"
          :placeholder="inputDialog.placeholder"
          maxlength="200"
          :auto-height="true"
        />
        <view class="input-dialog__actions">
          <button class="input-dialog__btn input-dialog__btn--cancel" @tap="closeInputDialog">{{ t('取消') }}</button>
          <button class="input-dialog__btn input-dialog__btn--confirm" @tap="confirmInputDialog">{{ t('提交') }}</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0-4 重写: my-orders 从"卖家发布的"改为"买家买到的"订单页
 * P0-6 修复: pageSize→size, state→status
 * P0-7 修复: 移除评价按钮（commonApi.comment 不存在，运行时必崩）
 * P0-1 修复: 确认收货调用 confirm 端点（非 updateStatus）
 */
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const activeTab = ref<'all' | 'unpaid' | 'receiving' | 'done'>('all')
const list = ref<SecondhandOrderResult[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)

const tabs = [
  { label: t('全部'), value: 'all' as const },
  { label: t('待付款'), value: 'unpaid' as const },
  { label: t('待收货'), value: 'receiving' as const },
  { label: t('已完成'), value: 'done' as const },
]

useLoad(() => loadData(1))

const switchTab = (tab: 'all' | 'unpaid' | 'receiving' | 'done') => {
  activeTab.value = tab
  loadData(1)
}

/**
 * 买家状态映射:
 * orderState=1 + escrowState=null → 待付款
 * orderState=2 + escrowState=0   → 待收货
 * orderState=2 + escrowState=1   → 已完成(已放款)
 * orderState=2 + escrowState=2   → 已退款
 * orderState=2 + escrowState=3   → 退款申请中
 */
const getBuyerState = (order: SecondhandOrderResult): string => {
  if (order.orderState === 1 && (order.escrowState === null || order.escrowState === undefined)) return 'unpaid'
  if (order.orderState === 2 && order.escrowState === 0) return 'receiving'
  if (order.orderState === 2 && order.escrowState === 1) return 'done'
  if (order.orderState === 2 && order.escrowState === 2) return 'refunded'
  if (order.orderState === 2 && order.escrowState === 3) return 'refund_pending'
  return 'unknown'
}

const buyerStateText = (order: SecondhandOrderResult): string => {
  const state = getBuyerState(order)
  const map: Record<string, string> = {
    unpaid: t('待付款'),
    receiving: t('待收货'),
    done: t('已完成'),
    refunded: t('已退款'),
    refund_pending: t('退款申请中'),
    unknown: t('未知'),
  }
  return map[state] || t('未知')
}

const buyerState = (order: SecondhandOrderResult): string => getBuyerState(order)

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  const requestTab = activeTab.value
  try {
    // P0-4修复: 使用 purchased 接口（买家视角）
    // P0-6修复: size/status 参数名对齐后端
    const statusMap: Record<string, number | undefined> = {
      all: undefined,
      unpaid: 1,    // orderState=1
      receiving: 2, // orderState=2
      done: 2,      // orderState=2（前端按 escrowState 二次筛选）
    }
    const res = await secondhandApi.purchased({ page: p, size: 10, status: statusMap[requestTab] }) as { list: SecondhandOrderResult[]; hasMore: boolean }
    if (requestTab !== activeTab.value) return
    let filtered = res.list || []
    // 待收货/已完成 tab 需按 escrowState 二次筛选
    if (requestTab === 'receiving') {
      filtered = filtered.filter(o => o.escrowState === 0)
    } else if (requestTab === 'done') {
      filtered = filtered.filter(o => o.escrowState === 1)
    }
    list.value = p === 1 ? filtered : [...list.value, ...filtered]
    hasMore.value = res.hasMore
    page.value = p
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const onRefresh = async () => {
  refreshing.value = true
  await loadData(1)
  refreshing.value = false
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

const formatPrice = (price: number | string | undefined): string => {
  if (price === null || price === undefined) return '0.00'
  const n = typeof price === 'string' ? parseFloat(price) : price
  return n.toFixed(2)
}

const formatTime = (time: string | undefined): string => {
  if (!time) return ''
  return time.replace('T', ' ').substring(0, 16)
}

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })

const handlePay = (order: SecondhandOrderResult) => {
  // 跳转支付页，仅传 itemId
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/payment?itemId=${order.id}` })
}

/** P0-1修复: 确认收货 — 调用 confirm 端点（非 updateStatus） */
const handleConfirm = (order: SecondhandOrderResult) => {
  Taro.showModal({
    title: t('确认收货'),
    content: t('确认已收到商品？确认后货款将打给卖家。'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await secondhandApi.confirm(order.id)
          Taro.showToast({ title: t('已确认'), icon: 'success' })
          loadData(1)
        } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
      }
    }
  })
}

/** P1: 买家申请退款 — BUG-13修复: 改用页面内自定义输入弹窗（showModal editable 部分微信版本不兼容） */
const handleRefund = (order: SecondhandOrderResult) => {
  openInputDialog(t('申请退款'), t('请输入退款原因'), true, async (reason) => {
    try {
      await secondhandApi.requestRefund(order.id, reason)
      Taro.showToast({ title: t('退款申请已提交'), icon: 'success' })
      loadData(1)
    } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
  })
}

/** P2: 评价订单 — BUG-13修复: 评价内容同样改用自定义输入弹窗 */
const handleReview = (order: SecondhandOrderResult) => {
  Taro.showActionSheet({
    itemList: ['⭐⭐⭐⭐⭐', '⭐⭐⭐⭐', '⭐⭐⭐', '⭐⭐', '⭐'],
    success: (res) => {
      const rating = 5 - res.tapIndex
      openInputDialog(t('评价'), t('写点什么吧...'), false, async (comment) => {
        try {
          await secondhandApi.submitReview(order.id, 'buyer', rating, comment)
          Taro.showToast({ title: t('评价成功'), icon: 'success' })
        } catch { Taro.showToast({ title: t('评价失败'), icon: 'none' }) }
      })
    }
  })
}

// ============ BUG-13修复: 自定义输入弹窗状态 ============
const inputDialog = reactive({
  visible: false,
  title: '',
  placeholder: '',
  value: '',
  required: false,
  onSubmit: null as null | ((value: string) => void),
})

const openInputDialog = (title: string, placeholder: string, required: boolean, onSubmit: (value: string) => void) => {
  inputDialog.title = title
  inputDialog.placeholder = placeholder
  inputDialog.value = ''
  inputDialog.required = required
  inputDialog.onSubmit = onSubmit
  inputDialog.visible = true
}

const closeInputDialog = () => {
  inputDialog.visible = false
}

const confirmInputDialog = () => {
  const value = inputDialog.value.trim()
  if (inputDialog.required && !value) {
    Taro.showToast({ title: inputDialog.placeholder, icon: 'none' })
    return
  }
  const onSubmit = inputDialog.onSubmit
  inputDialog.visible = false
  onSubmit?.(value)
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
  &__order-state--unpaid { color: #ff4d4f; }
  &__order-state--receiving { color: #f59e0b; }
  &__order-state--done { color: #10b981; }
  &__order-state--refunded { color: #6b7280; }
  &__order-state--refund_pending { color: #f59e0b; }
  &__order-state--unknown { color: #999; }
  &__card-body { display: flex; gap: 16rpx; }
  &__card-img { width: 140rpx; height: 140rpx; border-radius: 12rpx; flex-shrink: 0; }
  &__card-info { flex: 1; display: flex; flex-direction: column; justify-content: space-between; }
  &__card-title { font-size: 28rpx; font-weight: 600; color: #333; }
  &__card-price { font-size: 32rpx; color: #ff4d4f; font-weight: 700; }
  &__card-footer { display: flex; justify-content: space-between; align-items: center; margin-top: 16rpx; padding-top: 16rpx; border-top: 1rpx solid #f5f5f5; }
  &__card-time { font-size: 22rpx; color: #ccc; }
  &__card-actions { display: flex; gap: 12rpx; }
  &__refund-pending { font-size: 22rpx; color: #f59e0b; }
  &__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
  &__empty-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__loading { text-align: center; padding: 24rpx; font-size: 24rpx; color: #999; }
  &__no-more { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
}

/* BUG-13修复: 自定义输入弹窗样式 */
.input-dialog {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.5);
  z-index: 999;
  display: flex;
  align-items: center;
  justify-content: center;

  &__content {
    width: 80%;
    background: #fff;
    border-radius: 20rpx;
    padding: 32rpx;
  }

  &__title {
    font-size: 32rpx;
    font-weight: 600;
    text-align: center;
    margin-bottom: 24rpx;
    color: #333;
  }

  &__textarea {
    width: 100%;
    min-height: 160rpx;
    background: #f5f5f5;
    border-radius: 12rpx;
    padding: 20rpx;
    font-size: 28rpx;
    box-sizing: border-box;
  }

  &__actions {
    display: flex;
    gap: 16rpx;
    margin-top: 24rpx;
  }

  &__btn {
    flex: 1;
    height: 72rpx;
    line-height: 72rpx;
    border-radius: 36rpx;
    font-size: 28rpx;
    border: none;
    padding: 0;

    &--cancel { background: #f5f5f5; color: #666; }
    &--confirm { background: #4f46e5; color: #fff; }
  }
}
</style>
