<template>
  <view class="my-orders-page">
    <CustomNavBar :title="t('我的订单')" show-back />

    <!-- Tab 切换 -->
    <view class="orders-tabs">
      <view
        v-for="(tab, i) in tabs"
        :key="i"
        class="orders-tabs__item t-press"
        :class="{ 'orders-tabs__item--active': currentTab === i }"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab(i)">
        <text>{{ tab }}</text>
      </view>
    </view>

    <!-- 订单列表 -->
    <scroll-view scroll-y class="orders-scroll" @scrolltolower="loadMore">
      <view
        v-for="item in orders"
        :key="item.id"
        class="order-card t-press"
        hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
        <view class="order-card__header">
          <text class="order-card__title">{{ item.orderTitle }}</text>
          <text class="order-card__state" :class="`order-card__state--${item.orderState}`">
            {{ stateText(item.orderState) }}
          </text>
        </view>
        <text class="order-card__content">{{ item.orderContent }}</text>
        <view class="order-card__footer">
          <view class="order-card__info">
            <text class="order-card__price">¥{{ item.orderCost }}</text>
            <view class="order-card__route u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ item.orderStartPlace }} → {{ item.orderEndPlace }}</text></view>
          </view>
          <text class="order-card__time">{{ formatTime(item.createTime) }}</text>
        </view>

        <!-- 操作按钮 -->
        <!-- BUG-3修复: 按钮可用状态对齐后端状态机 PENDING(0)/PAID(1)/ACCEPTED(2)/FINISHED(5)/APPEALING(7)/CANCELLED(10)
             - 取消: 发布者 state=0（canCancel 含 0/1/2/7，这里保留最常见入口）
             - 确认完成: 仅发布者、state=2（confirmFinish 要求 ACCEPTED 且仅发布者可操作）
             - 申诉: state=2 或 5（canAppeal） -->
        <view v-if="showActions(item)" class="order-card__actions">
          <button
            v-if="item.orderState === 0 && currentTab === 0"
            class="order-card__btn order-card__btn--cancel"
            @tap.stop="handleCancel(item.id)"
          >{{ t('取消订单') }}</button>
          <button
            v-if="item.orderState === 2 && currentTab === 0"
            class="order-card__btn order-card__btn--finish"
            @tap.stop="handleFinish(item.id)"
          >{{ t('确认完成') }}</button>
          <!-- 接单者无"完成配送"入口: 后端 confirmFinish 仅允许发布者确认完成 -->
          <button
            v-if="(item.orderState === 2 || item.orderState === 5)"
            class="order-card__btn order-card__btn--appeal"
            @tap.stop="handleAppeal(item.id)"
          >{{ t('申诉') }}</button>
          <button
            v-if="(currentTab === 0 && item.applicantId) || (currentTab === 1 && item.publisherId)"
            class="order-card__btn order-card__btn--chat"
            @tap.stop="goChat(item)"
          >{{ currentTab === 0 ? t('联系接单人') : t('联系发布者') }}</button>
          <!-- V40: 骑手侧已完成订单"评价发布者"入口（后端 rateErrand 双向幂等，重复进入展示已评价态） -->
          <button
            v-if="currentTab === 1 && item.orderState === 5"
            class="order-card__btn order-card__btn--rate"
            @tap.stop="goRatePublisher(item.id)"
          >{{ t('评价发布者') }}</button>
        </view>
      </view>

      <!-- 空状态 -->
      <view v-if="!loading && orders.length === 0" class="orders-empty">
        <view class="medal"><view class="fi fi--xl fi-clipboard" /></view>
        <text class="orders-empty__text">{{ t('暂无订单') }}</text>
      </view>

      <!-- 加载状态 -->
      <view v-if="loading" class="orders-loading">
        <text>{{ t('加载中...') }}</text>
      </view>
      <view v-if="!hasMore && orders.length > 0" class="orders-nomore">
        <text>— {{ t('没有更多了') }} —</text>
      </view>
    </scroll-view>

    <!-- D15修复: 自定义申诉弹窗，替代 showModal editable（部分微信版本不兼容） -->
    <view v-if="appealDialog.visible" class="appeal-dialog t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="closeAppealDialog">
      <view class="appeal-dialog__content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="appeal-dialog__title">{{ t('申诉') }}</view>
        <textarea
          v-model="appealDialog.reason"
          class="appeal-dialog__textarea"
          :placeholder="t('请输入申诉原因')"
          maxlength="200"
          :auto-height="true"
        />
        <view class="appeal-dialog__actions">
          <button class="appeal-dialog__btn appeal-dialog__btn--cancel" @tap="closeAppealDialog">{{ t('取消') }}</button>
          <button class="appeal-dialog__btn appeal-dialog__btn--confirm" @tap="submitAppeal">{{ t('提交') }}</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad, useDidShow, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

const tabs = ['我的发布', '我的接取']
const currentTab = ref(0)

type Order = {
  // BUG-1修复: 后端 ErrandOrder 主键为 id（非 orderId）
  id: string
  orderState: number
  orderTitle?: string
  orderContent?: string
  orderCost?: number | string
  orderStartPlace?: string
  orderEndPlace?: string
  createTime?: string
  // BUG-11修复: 后端接单人字段为 applicantId（无 accepterId/riderId）
  applicantId?: string
  publisherId?: string
}

const orders = ref<Order[]>([])
const page = ref(1)
const pageSize = 10
const hasMore = ref(true)
const loading = ref(false)

// D15修复: 自定义申诉弹窗状态
const appealDialog = reactive({
  visible: false,
  orderId: '',
  reason: '',
})

useLoad((options) => {
  if (options?.tab) {
    currentTab.value = parseInt(options.tab) || 0
  }
  loadData(1)
})

usePullDownRefresh(() => {
  loadData(1).finally(() => Taro.stopPullDownRefresh())
})

// M-1 修复（v7-r2）: 双向评价在 errand-rate 页提交后仅 navigateBack，本页此前仅下拉刷新可救
// → 返回列表后订单状态/“评价发布者”入口陈旧。每次回到页面重拉当前 tab 第一页；
// 首次进入的 show 与 useLoad 的 loadData 重叠（loading 守卫在函数首行），天然去重不重复请求。
useDidShow(() => {
  loadData(1)
})

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      page: p,
      pageSize,
      // BUG-2修复: 后端 @RequestParam int role（0=发布 1=接单），传字符串会 400
      role: currentTab.value === 0 ? 0 : 1,
      schoolId: auth.schoolId,
    }
    const res = await errandApi.myOrders(params) as { list?: Order[]; records?: Order[] }
    const records = res?.list || res?.records || []
    if (p === 1) {
      orders.value = records
    } else {
      orders.value = [...orders.value, ...records]
    }
    hasMore.value = records.length === pageSize
    page.value = p
  } catch {
    if (p === 1) orders.value = []
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const switchTab = (i: number) => {
  if (currentTab.value === i) return
  currentTab.value = i
  hasMore.value = true
  loadData(1)
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    loadData(page.value + 1)
  }
}

// BUG-3修复: 状态码对齐后端 ErrandOrderState: PENDING(0)/PAID(1)/ACCEPTED(2)/FINISHED(5)/APPEALING(7)/CANCELLED(10)
const stateText = (s: number): string => {
  const map: Record<number, string> = {
    0: t('待接单'),
    1: t('已支付'),
    2: t('已接单'),
    5: t('已完成'),
    7: t('申诉中'),
    10: t('已取消'),
  }
  return map[s] || t('未知')
}

const showActions = (item: Order): boolean => {
  if (currentTab.value === 0) {
    // 发布者: 取消(0) / 确认完成(2) / 申诉(2,5)
    return [0, 2, 5].includes(item.orderState)
  }
  // 接单者: 申诉(2,5)，完成由发布者确认
  return [2, 5].includes(item.orderState)
}

const handleCancel = (orderId: string) => {
  Taro.showModal({
    title: t('提示'),
    content: t('确定取消此订单吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await errandApi.cancel(orderId)
          Taro.showToast({ title: t('已取消'), icon: 'none', duration: 800 })
          // BUG-3修复: 写入真实状态码 CANCELLED(10)
          updateOrderState(orderId, 10)
        } catch {
          Taro.showToast({ title: t('操作失败'), icon: 'none' })
        }
      }
    },
  })
}

const handleFinish = (orderId: string) => {
  Taro.showModal({
    title: t('提示'),
    content: t('确认完成此订单吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await errandApi.finish(orderId)
          Taro.showToast({ title: t('已完成'), icon: 'success', duration: 800 })
          // BUG-3修复: 写入真实状态码 FINISHED(5)
          updateOrderState(orderId, 5)
        } catch {
          Taro.showToast({ title: t('操作失败'), icon: 'none' })
        }
      }
    },
  })
}

// D15修复: 使用自定义弹窗替代 showModal editable
const handleAppeal = (orderId: string) => {
  appealDialog.orderId = orderId
  appealDialog.reason = ''
  appealDialog.visible = true
}

const closeAppealDialog = () => {
  appealDialog.visible = false
}

const submitAppeal = async () => {
  if (!appealDialog.reason.trim()) {
    Taro.showToast({ title: t('请输入申诉原因'), icon: 'none' })
    return
  }
  try {
    await errandApi.appeal(appealDialog.orderId, appealDialog.reason.trim())
    Taro.showToast({ title: t('申诉已提交'), icon: 'success', duration: 800 })
    // BUG-3修复: 写入真实状态码 APPEALING(7)
    updateOrderState(appealDialog.orderId, 7)
    appealDialog.visible = false
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const updateOrderState = (orderId: string, state: number) => {
  // BUG-1修复: 以 id 匹配订单
  const idx = orders.value.findIndex((o) => o.id === orderId)
  if (idx >= 0) {
    orders.value[idx].orderState = state
  }
}

const goDetail = (id: string) => {
  Taro.navigateTo({ url: `/package_errand/pages/errand-detail/index?id=${id}` })
}

const goChat = (item: Order) => {
  // BUG-11修复: 后端接单人字段为 applicantId；接单者视角联系发布者用 publisherId
  const targetId = currentTab.value === 0 ? item.applicantId : item.publisherId
  if (!targetId) {
    Taro.showToast({ title: currentTab.value === 0 ? t('暂无接单人') : t('参数错误'), icon: 'none' })
    return
  }
  const params = `userId=${targetId}&nickName=${encodeURIComponent('')}&headimgUrl=&orderId=${item.id}`
  Taro.navigateTo({ url: `/pages/chat/index?${params}` })
}

// V40: 骑手评价发布者入口 — 跳评价页并带 role=rider（方向仅影响文案，鉴权由后端按身份推断）
const goRatePublisher = (orderId: string) => {
  Taro.navigateTo({ url: `/package_errand/pages/errand-rate/index?id=${orderId}&role=rider` })
}

const formatTime = (timeStr?: string): string => {
  if (!timeStr) return ''
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const d = new Date(timeStr.replace(' ', 'T'))
  if (isNaN(d.getTime())) return ''
  const M = d.getMonth() + 1
  const D = d.getDate()
  const h = d.getHours()
  const m = d.getMinutes()
  const hh = h < 10 ? '0' + h : '' + h
  const mm = m < 10 ? '0' + m : '' + m
  return `${M}月${D}日 ${hh}:${mm}`
}
</script>

<style lang="scss">
.my-orders-page {
  min-height: 100vh;
  background: var(--bg-primary);
  display: flex;
  flex-direction: column;
}

.orders-tabs {
  display: flex;
  background: var(--bg-card);
  border-bottom: 1rpx solid var(--border-light);

  &__item {
    flex: 1;
    text-align: center;
    padding: 24rpx 0;
    font-size: var(--fs-28);
    color: var(--text-tertiary);
    transition: all 0.2s;

    &--active {
      color: var(--accent);
      font-weight: 600;
      border-bottom: 4rpx solid var(--accent);
    }
  }
}

.orders-scroll {
  flex: 1;
  height: calc(100vh - 200rpx);
}

.order-card {
  background: var(--bg-card);
  border-radius: 16rpx;
  padding: 24rpx;
  margin: 16rpx;

  &__header {
    display: flex;
    justify-content: space-between;
    align-items: center;
  }

  &__title {
    font-size: var(--fs-30);
    font-weight: 600;
    color: var(--text-primary);
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__state {
    font-size: var(--fs-24);
    padding: 4rpx 16rpx;
    border-radius: 8rpx;
    flex-shrink: 0;

    &--0 { background: var(--warning-bg); color: var(--warning); }
    &--1 { background: var(--info-bg); color: var(--info); }
    &--2 { background: var(--success-bg); color: var(--success); }
    &--5 { background: var(--border-light); color: var(--text-tertiary); }
    &--7 { background: var(--secondary-bg); color: var(--secondary); }
    &--10 { background: var(--danger-bg); color: var(--danger); }
  }

  &__content {
    display: block;
    font-size: var(--fs-26);
    color: var(--text-secondary);
    margin: 12rpx 0;
    overflow: hidden;
    text-overflow: ellipsis;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
  }

  &__footer {
    display: flex;
    justify-content: space-between;
    align-items: flex-end;
  }

  &__info {
    display: flex;
    flex-direction: column;
    gap: 4rpx;
  }

  &__price {
    font-size: var(--fs-36);
    color: var(--danger);
    font-weight: 700;
  }

  &__route {
    font-size: var(--fs-22);
    color: var(--text-tertiary);
  }

  &__time {
    font-size: var(--fs-22);
    color: var(--text-disabled);
  }

  &__actions {
    display: flex;
    gap: 16rpx;
    margin-top: 16rpx;
    padding-top: 16rpx;
    border-top: var(--hairline) solid var(--border-light);
  }

  &__btn {
    flex: 1;
    height: 64rpx;
    line-height: 64rpx;
    font-size: var(--fs-24);
    border-radius: 32rpx;
    border: none;
    padding: 0;

    &--cancel { background: var(--bg-primary); color: var(--text-secondary); }
    &--finish { background: var(--accent); color: #fff; }
    &--appeal { background: var(--danger-bg); color: var(--danger); }
    &--chat { background: var(--info-bg); color: var(--info); }
  }
}

.orders-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 160rpx 0;

  &__text {
    font-size: var(--fs-28);
    color: var(--text-tertiary);
    margin-top: 16rpx;
  }
}

.orders-loading, .orders-nomore {
  text-align: center;
  padding: 24rpx;
  font-size: var(--fs-22);
  color: var(--text-disabled);
}

/* D15修复: 申诉弹窗样式 */
.appeal-dialog {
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
    background: var(--bg-card);
    border-radius: 20rpx;
    padding: 32rpx;
  }

  &__title {
    font-size: var(--fs-32);
    font-weight: 600;
    text-align: center;
    margin-bottom: 24rpx;
    color: var(--text-primary);
  }

  &__textarea {
    width: 100%;
    min-height: 160rpx;
    background: var(--bg-primary);
    border-radius: 12rpx;
    padding: 20rpx;
    font-size: var(--fs-28);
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
    font-size: var(--fs-28);
    border: none;
    padding: 0;

    &--cancel { background: var(--bg-primary); color: var(--text-secondary); }
    &--confirm { background: var(--accent); color: #fff; }
    /* V40: 骑手"评价发布者" */
    &--rate { background: var(--accent); color: #fff; }
  }
}

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
